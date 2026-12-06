package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.net.URI;
import java.lang.classfile.Instruction;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaCodeUnitReference;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;

/// The reachability of the agent's public entries from its entry point (C-FAST-WIRING): the answer to "which public production entry
/// does `AgentMain` never reach". The analysis is over compiled classes, so what it sees is exactly what the JVM can run:
///
/// - A unit is a method, a constructor or a static initializer. The root is the entry point's method (by name). A unit is reached when
///   the root, or a reached unit, calls it (a call, a method reference or a constructor reference), or - for a static initializer -
///   when its class is touched (a reached unit of it, or a field access to it).
/// - A call names the receiver's static type, so it reaches the units of that name and parameter count in every class related to that
///   type (the type itself, a subtype, a supertype). An instance method of a class is reached through such a call only when the class
///   is instantiated (one of its constructors is reached); an interface method, a static method and a constructor need no instance.
/// - The body of a lambda belongs to the method that holds it (`lambda$grant$0` is `grant`); a method reference is a call by its holder.
///   A lambda handed out as a seam is not a class, so the seam's own units are judged by their callers.
/// - Overloads are told apart by parameter count, not by parameter types; a method reference carries no parameter count here, so it
///   reaches every overload of its name.
/// - An ENTRY is a public method or constructor of a public type (every enclosing type public too; the members of an interface are
///   public) that is not: a method that overrides one of a supertype outside the analysed classes (a JDK or library contract: the
///   framework calls it), a record accessor, an enum `values`/`valueOf`, a member of the JBCT marker record `unused`, or synthetic.
/// - THE CODEC CRITERION (C-SSTART-REFLECT): a record that the one JSON codec decodes is built by reflection, which no call edge shows. So a
///   reached unit that calls the codec (`org.pragmatica.json.JsonMapper`, a method named `read...`) with the class literal of a record AS
///   THE ARGUMENT of that call reaches that record's canonical constructor (C-V234-R1: a literal elsewhere in the same unit is no argument of it).
///   Both halves are needed: a decode call nothing reaches reaches nothing, and a class literal passed to any other call reaches nothing.
///   An entry is UNWIRED when no reached unit reaches it and the register of pending seams does not name it.
final class AgentWiring {
    private static final Pattern LAMBDA_OF = Pattern.compile("lambda\\$(.+)\\$\\d+");
    private static final String TOUCH = "<touch>";
    private static final String INIT = "<init>";
    private static final String CLINIT = "<clinit>";
    private static final String LITERAL = "<literal>";
    private static final String JSON_CODEC = "org.pragmatica.json.JsonMapper";
    private static final int ANY_ARITY = -1;

    private AgentWiring() {}

    /// What a unit reaches: the owner's type, a member name and a parameter count (`ANY_ARITY` for a method reference), or `TOUCH`.
    private record Edge(JavaClass owner, String name, int arity) {}

    /// The unwired entries of `classes` from `rootClass.rootMethod`, each as `Class#method(ParameterTypes) (File.java:line)`, sorted;
    /// `pending` holds the register's `Class.method` names, which are allowed to stay unreached.
    static List<String> unwired(JavaClasses classes, String rootClass, String rootMethod, Set<String> pending) {
        var units = classes.stream().flatMap(type -> type.getCodeUnits().stream()).toList();
        var reached = reach(units, edgesOf(classes, false), rootClass, rootMethod, false);

        return units.stream()
                    .filter(unit -> isEntry(unit, classes))
                    .filter(unit -> !reached.contains(unit))
                    .filter(unit -> !pending.contains(unit.getOwner().getSimpleName() + "." + unit.getName()))
                    .map(AgentWiring::describe)
                    .sorted()
                    .toList();
    }

    /// C-V241-R1 item 1: the classes (by simple name) of `forbidden` that a unit reachable from `rootClass.rootMethod` belongs to, each as `Class#method(ParameterTypes)`, sorted. The reach is the one of
    /// `unwired`, with TWO differences: every class counts as built (the poll step runs on objects `AgentMain` made, which the poll's own reach never constructs), and the body of a lambda handed to an executor (`submit`/`execute` called by the method that holds the lambda) belongs to the worker's thread, not to its holder, so a
    /// step that hands a call off is not a step that makes it.
    static List<String> reachedOf(JavaClasses classes, String rootClass, String rootMethod, Set<String> forbidden) {
        var units = classes.stream().flatMap(type -> type.getCodeUnits().stream()).toList();

        return reach(units, edgesOf(classes, true), rootClass, rootMethod, true).stream()
                                                                         .filter(unit -> forbidden.contains(unit.getOwner().getSimpleName()))
                                                                         .map(unit -> unit.getOwner().getSimpleName() + "#" + unit.getName() + "(" + String.join(",", unit.getRawParameterTypes().stream().map(JavaClass::getSimpleName).toList()) + ")")
                                                                         .sorted()
                                                                         .toList();
    }

    private static Map<JavaCodeUnit, List<Edge>> edgesOf(JavaClasses classes, boolean detached) {
        var edges = new HashMap<JavaCodeUnit, List<Edge>>();

        classes.forEach(type -> collect(type, edges, detached));
        return edges;
    }

    private static void collect(JavaClass type, Map<JavaCodeUnit, List<Edge>> edges, boolean detached) {
        var handed = detached ? handedCalls(type) : Map.<String, Map<String, Integer>> of();

        type.getCodeUnitAccessesFromSelf()
            .stream()
            .filter(access -> !handedOff(handed, access))
            .forEach(access -> add(edges,
                                      access.getOrigin(),
                                      new Edge(access.getTargetOwner(),
                                               access.getTarget().getName(),
                                               access instanceof JavaCodeUnitReference<?>
                                               ? ANY_ARITY
                                               : access.getTarget().getRawParameterTypes().size())));
        type.getFieldAccessesFromSelf().forEach(access -> add(edges, access.getOrigin(), new Edge(access.getTargetOwner(), TOUCH, 0)));
        var arguments = argumentLiterals(type);

        type.getCodeUnits()
            .forEach(unit -> unit.getReferencedClassObjects()
                                 .stream()
                                 .filter(literal -> arguments.getOrDefault(unit.getName() + unit.getDescriptor(), Set.of()).contains(literal.getValue().getName()))
                                 .forEach(literal -> add(edges, unit, new Edge(literal.getValue(), LITERAL, 0))));
    }

    /// The class literals of each method of `type` (keyed by name and descriptor) that are the ARGUMENT of a codec call: the instruction that
    /// loads the literal is immediately followed by the call, so nothing else consumes it first (`Objects.requireNonNull(Foo.class)` is a call of
    /// its own in between, a literal that is stored or mapped is followed by no codec call). The class file is read, because the call graph
    /// ArchUnit builds has no arguments (MARKED GUESS: the codec's `read...` methods take the target class last, as `readString(text, Foo.class)`).
    private static Map<String, Set<String>> argumentLiterals(JavaClass type) {
        var arguments = new HashMap<String, Set<String>>();

        type.getSource().ifPresent(source -> ClassFile.of().parse(bytes(source.getUri())).methods().forEach(method -> method.code().ifPresent(code -> {
            var instructions = code.elementList().stream().filter(Instruction.class::isInstance).map(Instruction.class::cast).toList();

            for (var index = 0; index + 1 < instructions.size(); index++) {
                if (instructions.get(index) instanceof ConstantInstruction.LoadConstantInstruction load
                    && load.constantEntry() instanceof ClassEntry literal
                    && instructions.get(index + 1) instanceof InvokeInstruction call
                    && call.owner().asInternalName().equals(JSON_CODEC.replace('.', '/'))
                    && call.name().stringValue().startsWith("read")) {
                    arguments.computeIfAbsent(method.methodName().stringValue() + method.methodType().stringValue(), key -> new HashSet<>())
                             .add(literal.asInternalName().replace('/', '.'));
                }
            }
        })));
        return arguments;
    }

    private static byte[] bytes(URI uri) {
        try (var in = uri.toURL().openStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void add(Map<JavaCodeUnit, List<Edge>> edges, JavaCodeUnit origin, Edge edge) {
        holders(origin).forEach(holder -> edges.computeIfAbsent(holder, key -> new ArrayList<>()).add(edge));
    }

    /// The source-level units that hold `unit`: itself, or for a lambda the units of its owner that hold it (`lambda$new$0` is a
    /// constructor, `lambda$static$0` the static initializer).
    private static List<JavaCodeUnit> holders(JavaCodeUnit unit) {
        return unit.getName().startsWith("lambda$")
               ? unit.getOwner().getCodeUnits().stream().filter(candidate -> candidate.getName().equals(holderName(unit.getName()))).toList()
               : List.of(unit);
    }

    /// The calls made inside the lambdas of each method of `type` that hands to an executor (it calls `submit` or `execute` on a `java.util.concurrent` type, itself or in a lambda it holds: `map.computeIfAbsent(id, key -> worker.submit(() -> ...))`),
    /// by the holder's name, each as `Owner#name/arity` with its count. The class file is read, because ArchUnit 1.4 counts a lambda's calls as its holder's own and shows no lambda unit. MARKED GUESS: a method that hands one lambda to an executor
    /// hands them all (a lambda it uses synchronously would be missed); the rule's failure input is a direct call, which stays.
    private static Map<String, Map<String, Integer>> handedCalls(JavaClass type) {
        var lambdaCalls = new HashMap<String, Map<String, Integer>>();
        var handing = new HashSet<String>();

        type.getSource().ifPresent(source -> ClassFile.of().parse(bytes(source.getUri())).methods().forEach(method -> method.code().ifPresent(code -> {
            var name = method.methodName().stringValue();
            var holder = sourceName(name);

            code.elementList().stream().filter(InvokeInstruction.class::isInstance).map(InvokeInstruction.class::cast).forEach(call -> {
                var owner = call.owner().asInternalName().replace('/', '.');

                if (owner.startsWith("java.util.concurrent.") && Set.of("submit", "execute").contains(call.name().stringValue())) {
                    handing.add(holder);
                }
                if (name.startsWith("lambda$")) {
                    lambdaCalls.computeIfAbsent(holder, key -> new HashMap<>()).merge(owner + "#" + call.name().stringValue() + "/" + call.typeSymbol().parameterCount(), 1, Integer::sum);
                }
            });
        })));
        lambdaCalls.keySet().retainAll(handing);
        return lambdaCalls;
    }

    /// True (once per call counted) for an access that is a call made inside a lambda its method hands to an executor.
    private static boolean handedOff(Map<String, Map<String, Integer>> handed, JavaCodeUnitAccess<?> access) {
        var counts = handed.get(access.getOrigin().getName());

        return counts != null && !(access instanceof JavaCodeUnitReference<?>) && taken(counts, access.getTargetOwner().getName() + "#" + access.getTarget().getName() + "/" + access.getTarget().getRawParameterTypes().size());
    }

    private static boolean taken(Map<String, Integer> counts, String key) {
        return counts.getOrDefault(key, 0) > 0 && counts.merge(key, -1, Integer::sum) >= 0;
    }

    private static String sourceName(String name) {
        return name.startsWith("lambda$")
               ? holderName(name)
               : name;
    }

    private static String holderName(String name) {
        var lambda = LAMBDA_OF.matcher(name);

        return lambda.matches()
               ? holderName(lambdaTarget(lambda.group(1)))
               : name;
    }

    private static String lambdaTarget(String held) {
        return switch (held) {
            case "new" -> INIT;
            case "static" -> CLINIT;
            default -> held;
        };
    }

    private static Set<JavaCodeUnit> reach(List<JavaCodeUnit> units, Map<JavaCodeUnit, List<Edge>> edges, String rootClass, String rootMethod, boolean everyClassBuilt) {
        var state = new Reach();

        if (everyClassBuilt) {
            units.forEach(unit -> state.instantiated.add(unit.getOwner()));
        }
        var changed = true;

        while (changed) {
            changed = false;
            for (var unit : units) {
                if (!state.reached.contains(unit) && state.eligible(unit, rootClass, rootMethod)) {
                    state.absorb(unit, edges.getOrDefault(unit, List.of()));
                    changed = true;
                }
            }
        }
        return state.reached;
    }

    /// The fixed point's state: the reached units, what they call, the touched classes and the instantiated ones.
    private static final class Reach {
        final Set<JavaCodeUnit> reached = new HashSet<>();
        final Map<String, List<JavaClass>> called = new HashMap<>();
        final Set<JavaClass> touched = new HashSet<>();
        final Set<JavaClass> instantiated = new HashSet<>();

        boolean eligible(JavaCodeUnit unit, String rootClass, String rootMethod) {
            return isRoot(unit, rootClass, rootMethod)
                   || (unit.getName().equals(CLINIT)
                       ? touched.contains(unit.getOwner())
                       : calledBySomeone(unit) && dispatchable(unit));
        }

        void absorb(JavaCodeUnit unit, List<Edge> edges) {
            reached.add(unit);
            touched.add(unit.getOwner());
            if (unit.getName().equals(INIT)) {
                instantiated.add(unit.getOwner());
            }
            edges.forEach(this::follow);
            edges.stream().filter(edge -> edge.name().equals(LITERAL)).map(Edge::owner).filter(JavaClass::isRecord).forEach(this::decoded);
        }

        /// The codec builds the record through its canonical constructor: one parameter per component.
        private void decoded(JavaClass record) {
            follow(new Edge(record, INIT, components(record)));
        }

        private static int components(JavaClass record) {
            return (int) record.getFields().stream().filter(field -> !field.getModifiers().contains(JavaModifier.STATIC)).count();
        }

        private void follow(Edge edge) {
            if (edge.name().equals(LITERAL)) {
                return;
            }
            touched.add(edge.owner());
            if (!edge.name().equals(TOUCH)) {
                called.computeIfAbsent(edge.name() + "/" + edge.arity(), key -> new ArrayList<>()).add(edge.owner());
            }
        }

        private boolean calledBySomeone(JavaCodeUnit unit) {
            return Stream.of(unit.getRawParameterTypes().size(), ANY_ARITY)
                         .flatMap(arity -> called.getOrDefault(unit.getName() + "/" + arity, List.of()).stream())
                         .anyMatch(target -> related(target, unit.getOwner(), unit.getName()));
        }

        private boolean dispatchable(JavaCodeUnit unit) {
            var owner = unit.getOwner();

            return unit.getName().equals(INIT)
                   || unit.getModifiers().contains(JavaModifier.STATIC)
                   || owner.isInterface()
                   || owner.isEnum()
                   || instantiated.contains(owner);
        }
    }

    private static boolean isRoot(JavaCodeUnit unit, String rootClass, String rootMethod) {
        return unit.getOwner().getName().equals(rootClass) && unit.getName().equals(rootMethod);
    }

    private static boolean related(JavaClass target, JavaClass owner, String name) {
        return name.equals(INIT)
               ? target.equals(owner)
               : target.isAssignableTo(owner.getName()) || owner.isAssignableTo(target.getName());
    }

    private static boolean isEntry(JavaCodeUnit unit, JavaClasses classes) {
        var owner = unit.getOwner();

        return unit.getModifiers().contains(JavaModifier.PUBLIC)
               && !unit.getModifiers().contains(JavaModifier.SYNTHETIC)
               && !unit.getModifiers().contains(JavaModifier.BRIDGE)
               && !unit.getName().equals(CLINIT)
               && publicChain(owner)
               && !owner.getSimpleName().equals("unused")
               && !generated(unit)
               && !overridesOutside(unit, classes);
    }

    private static boolean publicChain(JavaClass type) {
        return type.getModifiers().contains(JavaModifier.PUBLIC) && type.getEnclosingClass().map(AgentWiring::publicChain).orElse(true);
    }

    private static boolean generated(JavaCodeUnit unit) {
        var owner = unit.getOwner();

        return (owner.isEnum() && Set.of("values", "valueOf").contains(unit.getName()))
               || (owner.isAssignableTo(Record.class) && unit.getRawParameterTypes().isEmpty() && owner.tryGetField(unit.getName()).isPresent());
    }

    private static boolean overridesOutside(JavaCodeUnit unit, JavaClasses classes) {
        return unit instanceof JavaMethod method
               && !method.getModifiers().contains(JavaModifier.STATIC)
               && Stream.concat(method.getOwner().getAllRawSuperclasses().stream(), method.getOwner().getAllRawInterfaces().stream())
                        .filter(supertype -> !classes.contain(supertype.getName()))
                        .flatMap(supertype -> supertype.getMethods().stream())
                        .anyMatch(declared -> declared.getName().equals(method.getName())
                                              && declared.getRawParameterTypes().size() == method.getRawParameterTypes().size()
                                              && !declared.getModifiers().contains(JavaModifier.STATIC));
    }

    private static String describe(JavaCodeUnit unit) {
        var owner = unit.getOwner();
        var parameters = String.join(",", unit.getRawParameterTypes().stream().map(JavaClass::getSimpleName).toList());
        var top = outermost(owner).getSimpleName();

        return owner.getName().replace("org.pragmatica.temper.v2.agent.", "")
               + "#"
               + unit.getName()
               + "("
               + parameters
               + ") ("
               + top
               + ".java:"
               + unit.getSourceCodeLocation().getLineNumber()
               + ")";
    }

    private static JavaClass outermost(JavaClass type) {
        return type.getEnclosingClass().map(AgentWiring::outermost).orElse(type);
    }
}

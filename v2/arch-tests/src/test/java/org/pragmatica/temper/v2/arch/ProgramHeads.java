package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClass;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/// Where a class file builds an argument vector whose first element is a program name (C-S4H-GC-POM item 2). Argument vectors are built in three shapes, and the head is read from the class file:
/// - `List.of(h, ...)`, `Stream.of(h, ...)`, `Arrays.asList(h, ...)`, fixed arity or varargs: `h` is the first element;
/// - `UnitManager.command(program, args)`: `program` is the program the manager call names (the vector it returns starts with `env`).
/// A head counts only when it is a string literal shaped like a program name (`[a-z][a-z0-9_-]*`: an option such as `-c`, a property such as `MemoryMax=1` or a word list headed by `LoadState` is not one) and the
/// vector is not the argument list of a `UnitManager.command` call (that list follows the program). Not seen, by construction: a head that is not a literal, or a vector assembled from separate pieces: this is a
/// tripwire on the places that name a program, not a proof that nothing else does (the same stance as `StringSites`). The stack walk models only the instructions that an argument expression of a vector is made of;
/// any other instruction ends the walk and the site is skipped.
final class ProgramHeads {
    record Head(String site, String program) {}

    private static final Pattern PROGRAM_SHAPE = Pattern.compile("[a-z][a-z0-9_-]*");
    private static final Set<String> VECTORS = Set.of("java/util/List.of", "java/util/stream/Stream.of", "java/util/Arrays.asList");
    private static final String COMMAND = "org/pragmatica/temper/v2/agent/unit/UnitManager.command";

    private ProgramHeads() {}

    /// Every head the agent classes (but the mutation driver's: its own program, `MutateMain`) build, as `<class>#<method>` and the program.
    static List<Head> of(Iterable<JavaClass> classes) {
        var heads = new ArrayList<Head>();

        for (var javaClass : classes) {
            if (!javaClass.getPackageName().contains(".agent.mutate")) {
                heads.addAll(of(bytes(javaClass)));
            }
        }
        return heads;
    }

    static List<Head> of(byte[] classFile) {
        var model = ClassFile.of().parse(classFile);
        var heads = new ArrayList<Head>();

        model.methods().forEach(method -> method.code().ifPresent(code -> {
            var instructions = code.elementList().stream().filter(Instruction.class::isInstance).map(Instruction.class::cast).toList();

            for (int at = 0; at < instructions.size(); at++) {
                int index = at;
                headAt(instructions, index).ifPresent(program -> heads.add(new Head(model.thisClass().asInternalName() + "#" + method.methodName().stringValue(), program)));
            }
        }));
        return heads;
    }

    /// The programs among `heads` that `allowed` does not list, as `<class>#<method>: <program>`.
    static Set<String> outside(List<Head> heads, Set<String> allowed) {
        var offenders = new TreeSet<String>();

        heads.stream().filter(head -> !allowed.contains(head.program())).forEach(head -> offenders.add(head.site() + ": " + head.program()));
        return offenders;
    }

    private static java.util.Optional<String> headAt(List<Instruction> instructions, int at) {
        if (!(instructions.get(at) instanceof InvokeInstruction invoke)) {
            return java.util.Optional.empty();
        }

        var key = invoke.owner().asInternalName() + "." + invoke.name().stringValue();

        if (VECTORS.contains(key) && invoke.opcode() == Opcode.INVOKESTATIC && !followsCommand(instructions, at)) {
            return vectorHead(instructions, at, invoke).filter(text -> PROGRAM_SHAPE.matcher(text).matches());
        }
        if (key.equals(COMMAND)) {
            return literalAt(instructions, at, 2).filter(text -> PROGRAM_SHAPE.matcher(text).matches());
        }
        return java.util.Optional.empty();
    }

    private static boolean followsCommand(List<Instruction> instructions, int at) {
        return at + 1 < instructions.size() && instructions.get(at + 1) instanceof InvokeInstruction next && (next.owner().asInternalName() + "." + next.name().stringValue()).equals(COMMAND);
    }

    private static java.util.Optional<String> vectorHead(List<Instruction> instructions, int at, InvokeInstruction invoke) {
        var parameters = invoke.typeSymbol().parameterList();

        return parameters.size() == 1 && parameters.getFirst().isArray()
               ? arrayHead(instructions, at)
               : literalAt(instructions, at, parameters.size());
    }

    /// The literal that is the first of `count` arguments ending just before `at`, when that argument is the literal alone.
    private static java.util.Optional<String> literalAt(List<Instruction> instructions, int at, int count) {
        int start = walk(instructions, at, count);

        return start >= 0 && walk(instructions, at, count - 1) == start + 1
               ? text(instructions.get(start))
               : java.util.Optional.empty();
    }

    /// `anewarray; dup; iconst_0; ldc <head>` after the instruction that pushes the length.
    private static java.util.Optional<String> arrayHead(List<Instruction> instructions, int at) {
        int start = walk(instructions, at, 1);

        return start >= 0 && start + 4 < instructions.size()
               && instructions.get(start + 1) instanceof NewReferenceArrayInstruction
               && instructions.get(start + 2) instanceof StackInstruction dup && dup.opcode() == Opcode.DUP
               && instructions.get(start + 3) instanceof ConstantInstruction zero && Integer.valueOf(0).equals(zero.constantValue())
               ? text(instructions.get(start + 4))
               : java.util.Optional.empty();
    }

    private static java.util.Optional<String> text(Instruction instruction) {
        return instruction instanceof ConstantInstruction.LoadConstantInstruction load && load.constantValue() instanceof String literal
               ? java.util.Optional.of(literal)
               : java.util.Optional.empty();
    }

    /// The index of the first instruction of the `count` values that end just before `at`; `at` itself for none; -1 when an instruction the walk does not model, or a value shared with an earlier instruction, is met.
    private static int walk(List<Instruction> instructions, int at, int count) {
        int need = count;
        int index = at;

        while (need > 0) {
            index--;
            if (index < 0) {
                return -1;
            }

            var effect = effect(instructions.get(index));

            if (effect == null || need < effect[1]) {
                return -1;
            }
            need = need - effect[1] + effect[0];
        }
        return index;
    }

    /// `{popped, pushed}` in values (a long counts as one), or null for an instruction the walk does not model.
    private static int[] effect(Instruction instruction) {
        return switch (instruction) {
            case ConstantInstruction _, LoadInstruction _, NewObjectInstruction _ -> new int[]{0, 1};
            case FieldInstruction field -> field.opcode() == Opcode.GETSTATIC ? new int[]{0, 1} : field.opcode() == Opcode.GETFIELD ? new int[]{1, 1} : null;
            case InvokeInstruction invoke -> new int[]{invoke.typeSymbol().parameterCount() + (invoke.opcode() == Opcode.INVOKESTATIC ? 0 : 1), invoke.typeSymbol().returnType().descriptorString().equals("V") ? 0 : 1};
            case InvokeDynamicInstruction dynamic -> new int[]{dynamic.typeSymbol().parameterCount(), 1};
            case TypeCheckInstruction _, ConvertInstruction _, NewReferenceArrayInstruction _ -> new int[]{1, 1};
            case ArrayStoreInstruction _ -> new int[]{3, 0};
            case StackInstruction stack -> stack.opcode() == Opcode.DUP ? new int[]{1, 2} : null;
            default -> null;
        };
    }

    private static byte[] bytes(JavaClass javaClass) {
        var uri = javaClass.getSource().orElseThrow(() -> new IllegalStateException("no class file for " + javaClass.getName())).getUri();

        try (InputStream stream = uri.toURL().openStream()) {
            return stream.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.Source;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/// The call gate's rules (CTO, A-G4 r4; r4 §0 claims 2 and 4): a class outside the terms client module's classes (`CLIENT_CLASSES`, by name, not by package)
///
/// - ACCESS: depends on the terms package and is not in the pinned set;
/// - PROGRAM: names `temper-terms` (an exec of it by any spelling that is a literal: `new ProcessBuilder("temper-terms", ..)`,
///   `Runtime.exec("/usr/local/lib/temper-gate/temper-terms ..")`, `$HOME/.temper/agent/temper-terms`);
/// - PATH: names the terms files (`/etc/temper/terms`, `terms/<host>.toml`);
/// - HASH (C-WP9-TERMS E4): a class that uses `java.security.MessageDigest` and names a terms-file path (the PATH strings above) in the same
///   top-level class, the client's own classes included: `temper-terms sha256` is the only terms hasher. A path that reaches a
///   hashing class at run time, from another class or a setting, is not seen (the tripwire limit PATH has too);
/// - MEMINFO: names `/proc/meminfo` at a site not on the exception list (CTO ruling C-AG4-T1: every live meminfo value comes
///   from `temper-terms live`).
///
/// The meminfo exceptions are a CEILING (CTO C-AG4-T1): the exact sites allowed to keep reading `/proc/meminfo` until T3 moves
/// them behind TermsClient. A SITE is a symbol that names the literal, or a method that directly calls one that does (so a
/// consumer of such a reader, like WP3's Admission.memTotal, is a site too) [marked guess: one hop, not transitive].
/// - a site outside the exception list is red (MEMINFO);
/// - the list must equal the committed ceiling file exactly: an entry beyond the ceiling is red (CEILING), and a ceiling entry
///   missing from the list is red (CEILING-SLACK), so the ceiling can only shrink, by editing both;
/// - an entry whose site is gone is red (STALE-EXCEPTION) once `staleIsRed` is on; until then an entry may be absent, because the
///   sites arrive with S2 (WP1, WP3). `staleIsRed` is on as soon as the agent package `org.pragmatica.temper.v2.agent` is among
///   the analysed classes [marked guess; an explicit flag would also do]. PROGRAM and PATH have no exceptions, and the pinned
///   classes are subject to them too: a pinned class may call TermsClient, never name what is behind it.
final class TermsGate {
    static final String TERMS_PACKAGE = "org.pragmatica.temper.v2.terms";
    static final String PROGRAM_NAME = "temper-terms";
    static final String TERMS_DIRECTORY = "/etc/temper/terms";
    static final String MEMINFO = "/proc/meminfo";
    static final String MESSAGE_DIGEST = "java.security.MessageDigest";
    private static final Pattern TOML_UNDER_TERMS = Pattern.compile("terms/.*\\.toml");
    static final String AGENT_PACKAGE = "org.pragmatica.temper.v2.agent";
    private static final Pattern ENTRY = Pattern.compile("[^\\s:]+\\.java:[^\\s:]+");
    private static final String CEILING_RESOURCE = "/org/pragmatica/temper/v2/arch/meminfo-exception-ceiling.txt";

    /// The top-level classes of the terms client module (v2/temper-terms-client): the only classes exempt from the gate, since
    /// they are what runs the program and holds its names. The exemption is by class name, not by package: a class of
    /// another module that sits in `TERMS_PACKAGE` is gated like any other. A class added to the client module is gated until
    /// it is listed here (loud, the safe direction), and `TermsAccessArchTest` fails on a name that no analysed class has.
    static final Set<String> CLIENT_CLASSES = Set.of(TERMS_PACKAGE + ".Bytes",
                                                     TERMS_PACKAGE + ".Completed",
                                                     TERMS_PACKAGE + ".Count",
                                                     TERMS_PACKAGE + ".Ppm",
                                                     TERMS_PACKAGE + ".Runner",
                                                     TERMS_PACKAGE + ".Sha256",
                                                     TERMS_PACKAGE + ".TermsClient",
                                                     TERMS_PACKAGE + ".TermsError");

    private TermsGate() {}

    /// What the gate allows: the pinned classes, the meminfo exception entries (`<package path>/<File>.java:<symbol>`), the
    /// committed ceiling those entries must equal, and whether an entry without a site is red yet.
    record Policy(Set<String> pinned, List<String> meminfoExceptions, Set<String> ceiling, boolean staleIsRed) {
        static Policy policy(Set<String> pinned, List<String> meminfoExceptions, Set<String> ceiling, boolean staleIsRed) {
            return new Policy(pinned, meminfoExceptions, ceiling, staleIsRed);
        }
    }

    /// The committed ceiling: the exact sites, one per line, in a resource that is a file of its own, so growth of the list is a
    /// two-file change. `#` lines are comments.
    static Set<String> committedCeiling() {
        try (InputStream stream = TermsGate.class.getResourceAsStream(CEILING_RESOURCE)) {
            return new String(stream.readAllBytes()).lines()
                                                    .map(String::strip)
                                                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                                                    .collect(Collectors.toCollection(TreeSet::new));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// Whether the S2 agent module is among the analysed classes: from then on a ceiling entry without a site is stale.
    static boolean agentPresent(JavaClasses classes) {
        for (var javaClass : classes) {
            if (javaClass.getPackageName().equals(AGENT_PACKAGE) || javaClass.getPackageName().startsWith(AGENT_PACKAGE + ".")) {
                return true;
            }
        }
        return false;
    }

    static List<String> violations(JavaClasses classes, Policy policy) {
        var outside = new ArrayList<JavaClass>();

        classes.forEach(javaClass -> {
            if (!inTermsClient(javaClass)) {
                outside.add(javaClass);
            }
        });

        var found = new ArrayList<String>();

        found.addAll(access(classes, policy.pinned()));
        found.addAll(stalePins(classes, policy.pinned()));
        found.addAll(naming(outside, "PROGRAM", text -> text.contains(PROGRAM_NAME)));
        found.addAll(naming(outside, "PATH", TermsGate::namesTermsFile));
        found.addAll(hashing(classes));
        found.addAll(meminfo(outside, policy));
        return found;
    }

    /// The sites that name a terms path inside a top-level class that depends on `MessageDigest`. Every class is looked at, the
    /// client's and the pinned ones too: no class is exempt, since no class may hash a terms file.
    private static List<String> hashing(JavaClasses classes) {
        var digesting = new HashSet<String>();
        var inside = new ArrayList<JavaClass>();

        classes.forEach(javaClass -> {
            if (javaClass.getDirectDependenciesFromSelf().stream().anyMatch(dependency -> dependency.getTargetClass().getName().equals(MESSAGE_DIGEST))) {
                digesting.add(topLevel(javaClass));
            }
        });
        classes.forEach(javaClass -> {
            if (digesting.contains(topLevel(javaClass))) {
                inside.add(javaClass);
            }
        });
        return sites(inside, TermsGate::namesTermsFile).stream()
                                                       .map(site -> "HASH " + site + " names a terms path in a class that uses " + MESSAGE_DIGEST
                                                                    + ": `temper-terms sha256` is the only terms hasher")
                                                       .toList();
    }

    private static boolean namesTermsFile(String text) {
        return text.contains(TERMS_DIRECTORY) || TOML_UNDER_TERMS.matcher(text).find();
    }

    private static boolean inTermsClient(JavaClass javaClass) {
        return CLIENT_CLASSES.contains(topLevel(javaClass));
    }

    /// The top-level class a (possibly nested or anonymous) class belongs to.
    private static String topLevel(JavaClass javaClass) {
        var name = javaClass.getName();
        var nested = name.indexOf('$');

        return nested < 0 ? name : name.substring(0, nested);
    }

    private static List<String> access(JavaClasses classes, Set<String> pinned) {
        DescribedPredicate<JavaClass> subject = describe("outside the terms client classes and not pinned",
                                                         javaClass -> !inTermsClient(javaClass) && !pinned.contains(topLevel(javaClass)));
        ArchRule rule = noClasses().that(subject)
                                   .should()
                                   .dependOnClassesThat()
                                   .resideInAPackage(TERMS_PACKAGE + "..")
                                   .allowEmptyShould(true)
                                   .because("only the pinned classes may call TermsClient");

        return rule.evaluate(classes)
                   .getFailureReport()
                   .getDetails()
                   .stream()
                   .map(detail -> "ACCESS " + detail)
                   .toList();
    }

    private static List<String> stalePins(JavaClasses classes, Set<String> pinned) {
        return pinned.stream()
                     .filter(name -> !classes.contain(name))
                     .sorted()
                     .map(name -> "STALE-PIN pinned class " + name + " is not among the analysed classes: remove it from the pinned set")
                     .toList();
    }

    private static List<String> naming(List<JavaClass> classes, String rule, Predicate<String> naming) {
        return sites(classes, naming).stream()
                                     .map(site -> rule + " " + site + " names a string the terms client owns")
                                     .toList();
    }

    private static List<String> meminfo(List<JavaClass> classes, Policy policy) {
        var sites = meminfoSites(classes);
        var listed = new HashSet<>(policy.meminfoExceptions());
        var found = new ArrayList<String>();

        policy.meminfoExceptions().stream().filter(entry -> !ENTRY.matcher(entry).matches())
              .forEach(entry -> found.add("EXCEPTION-MALFORMED entry '" + entry + "' is not <path>/<File>.java:<symbol>"));
        if (listed.size() != policy.meminfoExceptions().size()) {
            found.add("EXCEPTION-DUPLICATE the meminfo exception list names a site twice");
        }
        sites.stream().filter(site -> !listed.contains(site))
             .forEach(site -> found.add("MEMINFO " + site + " names or calls a reader of " + MEMINFO + ": read it through temper-terms live (TermsClient.live*)"));
        if (policy.staleIsRed()) {
            listed.stream().filter(entry -> !sites.contains(entry)).sorted()
                  .forEach(entry -> found.add("STALE-EXCEPTION entry " + entry + " names no " + MEMINFO + " site any more: remove it from the list and the ceiling"));
        }
        found.addAll(ceiling(policy.meminfoExceptions(), policy.ceiling()));
        return found;
    }

    private static List<String> ceiling(List<String> entries, Set<String> ceiling) {
        var found = new ArrayList<String>();

        entries.stream().filter(entry -> !ceiling.contains(entry)).sorted()
               .forEach(entry -> found.add("CEILING entry " + entry + " is beyond the committed ceiling " + ceiling + ": the list can only shrink"));
        ceiling.stream().filter(entry -> !entries.contains(entry)).sorted()
               .forEach(entry -> found.add("CEILING-SLACK ceiling entry " + entry + " is not in the list: remove it from the ceiling file (a slack ceiling is room to add it back)"));
        return found;
    }

    /// The sites that name the literal, plus the methods that directly call one of those methods (one hop).
    /// How many times `method` of the class named `className` loads the meminfo path (C-AG4-T1: the HostPath exception is keyed to
    /// its static initializer, which the site list sees as one site however many fields name the path, so the count is pinned).
    static long meminfoLoads(JavaClasses classes, String className, String method) {
        return StringSites.loads(bytes(classes.get(className)), method, text -> text.contains(MEMINFO));
    }

    private static Set<String> meminfoSites(List<JavaClass> classes) {
        var sites = sites(classes, text -> text.contains(MEMINFO));
        var withCallers = new TreeSet<>(sites);

        classes.forEach(javaClass -> javaClass.getMethods().forEach(method -> {
            if (method.getMethodCallsFromSelf().stream().anyMatch(call -> sites.contains(file(call.getTargetOwner()) + ":" + call.getTarget().getName()))) {
                withCallers.add(file(javaClass) + ":" + method.getName());
            }
        }));
        return withCallers;
    }

    /// Every `<path>/<File>.java:<symbol>` at which one of the classes holds a string for which `naming` is true.
    private static Set<String> sites(List<JavaClass> classes, Predicate<String> naming) {
        var sites = new TreeSet<String>();

        classes.forEach(javaClass -> StringSites.symbols(bytes(javaClass), naming)
                                                .forEach(symbol -> sites.add(file(javaClass) + ":" + symbol)));
        return sites;
    }

    private static String file(JavaClass javaClass) {
        var fileName = javaClass.getSource().flatMap(Source::getFileName).orElse(topLevel(javaClass).replaceAll(".*\\.", "") + ".java");

        return javaClass.getPackageName().replace('.', '/') + "/" + fileName;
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

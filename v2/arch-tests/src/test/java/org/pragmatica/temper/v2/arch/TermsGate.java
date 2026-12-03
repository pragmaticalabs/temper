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
import java.util.regex.Pattern;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.Source;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/// The call gate's rules (CTO, A-G4 r4; r4 §0 claims 2 and 4): a class outside TermsClient's package
///
/// - ACCESS: depends on the terms package and is not in the pinned set;
/// - PROGRAM: names `temper-terms` (an exec of it by any spelling that is a literal: `new ProcessBuilder("temper-terms", ..)`,
///   `Runtime.exec("/usr/local/lib/temper-gate/temper-terms ..")`, `$HOME/.temper/agent/temper-terms`);
/// - PATH: names the terms files (`/etc/temper/terms`, `terms/<host>.toml`);
/// - MEMINFO: names `/proc/meminfo` at a site not on the exception list (CTO ruling C-AG4-T1: every live meminfo value comes
///   from `temper-terms live`).
///
/// The exception list is ratcheted: an unlisted site is red; an entry whose site is gone is red (STALE-EXCEPTION); and an
/// entry added is red, because the list must be exactly as long as the committed ceiling (CEILING / CEILING-SLACK). PROGRAM
/// and PATH have no exceptions, and the pinned classes are subject to them too: a pinned class may call TermsClient, never
/// name what is behind it.
final class TermsGate {
    static final String TERMS_PACKAGE = "org.pragmatica.temper.v2.terms";
    static final String PROGRAM_NAME = "temper-terms";
    static final String TERMS_DIRECTORY = "/etc/temper/terms";
    static final String MEMINFO = "/proc/meminfo";
    private static final Pattern TOML_UNDER_TERMS = Pattern.compile("terms/.*\\.toml");
    private static final Pattern ENTRY = Pattern.compile("[^\\s:]+\\.java:[^\\s:]+");
    private static final String CEILING_RESOURCE = "/org/pragmatica/temper/v2/arch/meminfo-exception-ceiling.txt";

    private TermsGate() {}

    /// What the gate allows: the pinned classes, the meminfo exception entries (`<package path>/<File>.java:<symbol>`), and
    /// the ceiling the list must equal.
    record Policy(Set<String> pinned, List<String> meminfoExceptions, int ceiling) {
        static Policy policy(Set<String> pinned, List<String> meminfoExceptions, int ceiling) {
            return new Policy(pinned, meminfoExceptions, ceiling);
        }
    }

    /// The committed ceiling: one integer in a resource that is a file of its own, so growth of the list is a two-file change.
    static int committedCeiling() {
        try (InputStream stream = TermsGate.class.getResourceAsStream(CEILING_RESOURCE)) {
            return Integer.parseInt(new String(stream.readAllBytes()).strip());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<String> violations(JavaClasses classes, Policy policy) {
        var outside = new ArrayList<JavaClass>();

        classes.forEach(javaClass -> {
            if (!inTermsPackage(javaClass)) {
                outside.add(javaClass);
            }
        });

        var found = new ArrayList<String>();

        found.addAll(access(classes, policy.pinned()));
        found.addAll(stalePins(classes, policy.pinned()));
        found.addAll(naming(outside, "PROGRAM", text -> text.contains(PROGRAM_NAME)));
        found.addAll(naming(outside, "PATH", TermsGate::namesTermsFile));
        found.addAll(meminfo(outside, policy));
        return found;
    }

    private static boolean namesTermsFile(String text) {
        return text.contains(TERMS_DIRECTORY) || TOML_UNDER_TERMS.matcher(text).find();
    }

    private static boolean inTermsPackage(JavaClass javaClass) {
        return javaClass.getPackageName().equals(TERMS_PACKAGE) || javaClass.getPackageName().startsWith(TERMS_PACKAGE + ".");
    }

    /// The top-level class a (possibly nested or anonymous) class belongs to.
    private static String topLevel(JavaClass javaClass) {
        var name = javaClass.getName();
        var nested = name.indexOf('$');

        return nested < 0 ? name : name.substring(0, nested);
    }

    private static List<String> access(JavaClasses classes, Set<String> pinned) {
        DescribedPredicate<JavaClass> subject = describe("outside the terms package and not pinned",
                                                         javaClass -> !inTermsPackage(javaClass) && !pinned.contains(topLevel(javaClass)));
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
        var sites = sites(classes, text -> text.contains(MEMINFO));
        var listed = new HashSet<>(policy.meminfoExceptions());
        var found = new ArrayList<String>();

        policy.meminfoExceptions().stream().filter(entry -> !ENTRY.matcher(entry).matches())
              .forEach(entry -> found.add("EXCEPTION-MALFORMED entry '" + entry + "' is not <path>/<File>.java:<symbol>"));
        if (listed.size() != policy.meminfoExceptions().size()) {
            found.add("EXCEPTION-DUPLICATE the meminfo exception list names a site twice");
        }
        sites.stream().filter(site -> !listed.contains(site))
             .forEach(site -> found.add("MEMINFO " + site + " names " + MEMINFO + ": read it through temper-terms live (TermsClient.live*)"));
        listed.stream().filter(entry -> !sites.contains(entry)).sorted()
              .forEach(entry -> found.add("STALE-EXCEPTION entry " + entry + " names no " + MEMINFO + " site any more: remove it"));
        found.addAll(ceiling(policy));
        return found;
    }

    private static List<String> ceiling(Policy policy) {
        var entries = policy.meminfoExceptions().size();

        if (entries > policy.ceiling()) {
            return List.of("CEILING the meminfo exception list has " + entries + " entries, above the committed ceiling " + policy.ceiling() + ": the list can only shrink");
        }
        return entries < policy.ceiling()
               ? List.of("CEILING-SLACK the meminfo exception list has " + entries + " entries, below the committed ceiling " + policy.ceiling() + ": lower the ceiling to " + entries
                         + " (a slack ceiling is room to add entries)")
               : List.of();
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

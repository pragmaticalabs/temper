package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;


/// The project-selection-without-`-am` refusal (#372, ruling C-372b). Under v2 every job starts with an empty Maven repository, so any
/// selection of projects (`-pl`/`--projects`, `-rf`/`--resume-from`, in the separate, attached and `=` spellings, repeated or not) can
/// resolve the modules it does not select only when `-am`/`--also-make` builds them in that job; without it the run sits in the queue
/// and dies in seconds. This is an argv check: no pom is read, Maven's reactor resolution is not re-implemented. A whole-reactor build
/// (no selector) passes; `--tests` exempts nothing.
/// `--bootstrap` exempts a selection from `-am` (#533): its pre-step installs the listed modules with their upstream (`install -DskipTests
/// -pl <modules> -am`) in the same job, so a `-pl` whose every entry is one of the listed modules finds everything it needs; any `-pl`
/// spelling counts, repeated or comma-joined. It does not exempt `-rf`/`--resume-from` (a resume point reaches modules the pre-step never
/// built), `-amd` (the dependents it adds have upstream the pre-step did not install), an entry that is not in the list, an exclusion (`!x`, `-x`) or an argument the table does not classify (fail closed). The
/// controller does not apply this check (it reads `Spec`, not argv), so there is no second site.
/// MARKED GUESS (for the CTO): module entries are compared as written, so `./x` or a trailing `/` is not `x` and is refused; an exclusion-only selection such as `-pl !a` counts as a selection and needs `-am`; the check also runs for
/// `exec`, whose argv is taken to be a Maven command line when it carries these selectors; there is no override flag, because an empty
/// repository leaves no artifact for one to name.
public sealed interface ReactorCheck {
    Set<String> ALSO_MAKE = Set.of("-am", "--also-make");
    List<String> SELECTORS = List.of("-pl", "--projects", "-rf", "--resume-from");

    /// The command as given when it is a whole-reactor build or carries `-am`/`--also-make`; a usage refusal naming the fix otherwise.
    static Result<List<String>> check(String kind, List<String> command, Option<List<String>> bootstrap) {
        return selects(command) && command.stream()
                                          .noneMatch(ALSO_MAKE::contains) && !selectsOnly(command, bootstrap)
               ? Refusal.usage(kind
                              + ": the Maven arguments select projects (" + String.join("/", SELECTORS)
                              + ") without -am; every job starts with an empty Maven repository, so the modules the selection depends on"
                              + " are not there unless the job builds them: add -am (or --also-make), or with --bootstrap select only the modules it lists").<List<String>> result()
               : Result.success(command);
    }

    /// True when `--bootstrap` is present and the selection is `-pl` entries all listed in it: no resume point, no exclusion, nothing unclassified.
    private static boolean selectsOnly(List<String> command, Option<List<String>> bootstrap) {
        var arguments = Arguments.arguments(command);

        return bootstrap.map(modules -> arguments.allClassified()
                                        && reachesOnlyListed(arguments)
                                        && projects(arguments).allMatch(modules::contains))
                        .or(false);
    }

    /// No resume point and no `-amd`: dependents of the selection are built in the job but their own upstream is not installed.
    private static boolean reachesOnlyListed(Arguments arguments) {
        return arguments.options()
                        .stream()
                        .noneMatch(applied -> applied.option() == MavenOption.RESUME_FROM || applied.option() == MavenOption.ALSO_MAKE_DEPENDENTS);
    }

    /// The comma-separated entries of every `-pl`/`--projects`; a `-pl` without a value yields the empty entry, which no module list holds.
    private static Stream<String> projects(Arguments arguments) {
        return arguments.options()
                        .stream()
                        .filter(applied -> applied.option() == MavenOption.PROJECTS)
                        .flatMap(applied -> Stream.of(applied.value().or("").split(",", -1)));
    }

    /// True when the arguments select projects or a resume point, in any spelling.
    static boolean selects(List<String> command) {
        return command.stream()
                      .anyMatch(ReactorCheck::selector);
    }

    private static boolean selector(String token) {
        return SELECTORS.stream().anyMatch(name -> token.equals(name) || token.startsWith(name) && isAttached(name,
                                                                                                              token));
    }

    /// `--projects=x` and `--resume-from=x` carry `=`; `-plx` and `-rfx` are attached; `--projectsx` is some other flag.
    private static boolean isAttached(String name, String token) {
        return name.startsWith("--")
               ? token.charAt(name.length()) == '='
               : token.length() > name.length();
    }

    record unused() implements ReactorCheck {}
}

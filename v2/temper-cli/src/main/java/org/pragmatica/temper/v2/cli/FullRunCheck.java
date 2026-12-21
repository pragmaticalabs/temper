package org.pragmatica.temper.v2.cli;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.Arguments;


/// The host-full-run refusal (C-BUILDS-1221 T4, CTO ruling Q1-Q3 2026-12-21; C-506-R), an argv check like `BuildCheck`: CI is the full run, so
/// a whole-reactor `build` (no -pl/-rf selector and no `-f` naming a sub-module pom), naming no `--tests` and no `--its`, to a phase that
/// includes test (-DskipTests stays full: the whole-reactor cost is the point) and not a `--bootstrap` build must say what CI cannot
/// run with `--full-reason "<text>"`; the flag on any other build is refused, so it stays meaningful. The reason is not sent to the
/// server (CLI only): it is printed as a line after the answer.
public sealed interface FullRunCheck {
    int MAX_REASON = 200;

    /// The reason to print: some for a full run that gave one, none for any other build without the flag; a usage refusal otherwise.
    static Result<Option<String>> check(List<String> argv, SubmitVerbs.Options options, Option<String> reason) {
        return isFullRun(argv, options)
               ? reason.fold(FullRunCheck::missing, FullRunCheck::valid)
               : reason.fold(() -> Result.success(Option.<String> none()), _ -> notFullRun());
    }

    private static boolean isFullRun(List<String> argv, SubmitVerbs.Options options) {
        return options.tests()
                      .isEmpty()
               && options.its()
                         .isEmpty()
               && !options.bootstrap()
                          .isPresent()
               && !ReactorCheck.selects(argv)
               && !selectsSubPom(Arguments.arguments(argv))
               && Arguments.arguments(argv).runsTests();
    }

    /// C-506-R F3: `-f <path>` other than the root pom (pom.xml, ./pom.xml, .) builds a sub-module, so it selects.
    private static boolean selectsSubPom(Arguments arguments) {
        return arguments.options()
                        .stream()
                        .filter(applied -> applied.option() == Arguments.MavenOption.FILE)
                        .anyMatch(applied -> applied.value()
                                                    .fold(() -> false,
                                                          FullRunCheck::isSubPom));
    }

    private static boolean isSubPom(String file) {
        var path = Path.of(file).normalize().toString();

        return ! path.isEmpty() && !path.equals("pom.xml");
    }

    private static Result<Option<String>> missing() {
        return Refusal.usage("a host full run needs --full-reason \"<what CI cannot run>\": CI is the full run (C-BUILDS-1221 T4)").<Option<String>> result();
    }

    private static Result<Option<String>> notFullRun() {
        return Refusal.usage("--full-reason is for a whole-reactor build only (no -pl/-rf/-f selector, no --tests/--its, no --bootstrap, a phase that includes test); this build is not one").<Option<String>> result();
    }

    private static Result<Option<String>> valid(String reason) {
        var text = reason.strip().replaceAll("\\s*\\R\\s*", " ");

        return text.isEmpty() || text.length() > MAX_REASON
               ? Refusal.usage("--full-reason must be 1 to " + MAX_REASON
                              + " characters after trimming: say what CI cannot run").<Option<String>> result()
               : Result.success(Option.some(text));
    }

    record unused() implements FullRunCheck {}
}

package org.pragmatica.temper.v2.cli;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.Arguments;


/// The host-full-run refusal (C-BUILDS-1221 T4, CTO ruling Q1-Q3 2026-12-21), an argv check like `BuildCheck`: CI is the full run, so a
/// `build` that selects no module, names no `--tests` and no `--its`, runs tests and is not a `--bootstrap` build must say what CI cannot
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
               && Arguments.arguments(argv).runsTests();
    }

    private static Result<Option<String>> missing() {
        return Refusal.usage("a host full run needs --full-reason \"<what CI cannot run>\": CI is the full run (C-BUILDS-1221 T4)").<Option<String>> result();
    }

    private static Result<Option<String>> notFullRun() {
        return Refusal.usage("--full-reason is for a host full run only (no -pl, no --tests/--its, no --bootstrap, an argv that runs tests); this build is not one").<Option<String>> result();
    }

    private static Result<Option<String>> valid(String reason) {
        var text = reason.strip();

        return text.isEmpty() || text.length() > MAX_REASON
               ? Refusal.usage("--full-reason must be 1 to " + MAX_REASON
                              + " characters after trimming: say what CI cannot run").<Option<String>> result()
               : Result.success(Option.some(text));
    }

    record unused() implements FullRunCheck {}
}

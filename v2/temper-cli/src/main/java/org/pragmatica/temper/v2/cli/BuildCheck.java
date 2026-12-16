package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.Arguments;


/// A submit-time refusal of a `build` (#403, ruling T-403-1), an argv check like `ReactorCheck`: no pom is read.
/// `--tests` with a phase that reaches `integration-test` and no `--its`: `--tests` selects surefire only, so failsafe would run every
/// integration test. `-DskipITs` (any define of it) exempts. Whether --tests matched anything is #405, not checked here.
public sealed interface BuildCheck {
    Set<String> SKIP_ITS = Set.of("skipITs");

    static Result<List<String>> check(List<String> argv, SubmitVerbs.Options options) {
        var arguments = Arguments.arguments(argv);

        if (!options.tests().isEmpty() && options.its().isEmpty() && arguments.runsIntegrationTests() && !arguments.defines(SKIP_ITS)) {
            return Refusal.usage("build: --tests selects unit tests only (surefire); the phase reaches integration-test, so failsafe would run"
                                + " EVERY integration test: add --its <classes> to select them, or -DskipITs to run none").<List<String>> result();
        }

        return Result.success(argv);
    }

    record unused() implements BuildCheck {}
}

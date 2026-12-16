package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.spec.Arguments;


/// Two submit-time refusals of a `build` (#403, ruling T-403-1), argv checks like `ReactorCheck`: no pom is read.
/// (1) A direct goal of the jbct plugin (`jbct:` prefix, `jbct-maven-plugin`, or `org.pragmatica-lite:jbct-maven-plugin[:version]:goal`) without
/// `--bootstrap`: every job starts with an empty Maven repository and a plugin the reactor builds is not in central, so the goal cannot resolve
/// unless a pre-step installs it. The message gives the flag to add. The module path `jbct/jbct-maven-plugin` is the pragmatica layout (CTO-accepted). ROLLOUT: not to be deployed before every agent runs #379.
/// (2) `--tests` with a phase that reaches `integration-test` and no `--its`: `--tests` selects surefire only, so failsafe would run every
/// integration test. `-DskipITs` (any define of it) exempts. Whether --tests matched anything is #405, not checked here.
public sealed interface BuildCheck {
    String JBCT_MODULE = "jbct/jbct-maven-plugin";
    Set<String> SKIP_ITS = Set.of("skipITs");

    static Result<List<String>> check(List<String> argv, SubmitVerbs.Options options) {
        var arguments = Arguments.arguments(argv);

        if (arguments.goals().stream().anyMatch(BuildCheck::jbctGoal) && !options.bootstrap().isPresent()) {
            return Refusal.usage("build: the Maven arguments invoke a goal of the jbct plugin, which the reactor builds and central does not have,"
                                + " and every job starts with an empty Maven repository: add --bootstrap " + JBCT_MODULE
                                + " (a pre-step installs the plugin in the job's own repository before the goal runs)").<List<String>> result();
        }

        if (!options.tests().isEmpty() && options.its().isEmpty() && arguments.runsIntegrationTests() && !arguments.defines(SKIP_ITS)) {
            return Refusal.usage("build: --tests selects unit tests only (surefire); the phase reaches integration-test, so failsafe would run"
                                + " EVERY integration test: add --its <classes> to select them, or -DskipITs to run none").<List<String>> result();
        }

        return Result.success(argv);
    }

    private static boolean jbctGoal(String goal) {
        var parts = goal.split(":");

        return parts[0].equals("jbct") || parts[0].equals("jbct-maven-plugin") || parts.length >= 3
                                                                                  && parts[0].equals("org.pragmatica-lite")
                                                                                  && parts[1].equals("jbct-maven-plugin");
    }

    record unused() implements BuildCheck {}
}

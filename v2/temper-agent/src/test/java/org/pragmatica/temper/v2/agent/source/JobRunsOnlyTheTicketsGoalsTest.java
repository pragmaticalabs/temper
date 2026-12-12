package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// CTO 2026-12-12: job.sh has no gate. The `license:check jbct:check compile` goals (a guess) never matched the repository's own build, so a job runs exactly the goals its ticket names, for a bundle
/// source and a sha source alike, and a lane that wants `jbct:check` names it in its spec. The flags of the gate (`--no-gate`, `--gate-goals`) are gone: job.sh refuses them as unknown arguments.
class JobRunsOnlyTheTicketsGoalsTest {
    @TempDir
    Path root;

    @Test
    void aBundleSourceRunsTheTicketsGoalsAndNothingBeforeThem() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).as("one mvn call: the ticket's own").hasSize(1);
        assertThat(fx.calls().getFirst()).contains("ARGS=-B test");
        assertThat(fx.file("trace")).doesNotContain("gate");
        assertThat(Files.exists(fx.out.resolve("gate"))).as("no gate file").isFalse();
        assertThat(Files.exists(fx.out.resolve("gate.log"))).as("no gate log").isFalse();
    }

    @Test
    void theGateFlagsAreUnknownArguments() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var noGate = fx.job("--bundle", fx.bundle.toString(), "--no-gate", "--", "test");
        var goals = fx.job("--bundle", fx.bundle.toString(), "--gate-goals", "compile", "--", "test");

        assertThat(noGate.exit()).as(noGate.output()).isEqualTo(2);
        assertThat(noGate.output()).contains("unknown argument --no-gate");
        assertThat(goals.exit()).as(goals.output()).isEqualTo(2);
        assertThat(goals.output()).contains("unknown argument --gate-goals");
        assertThat(fx.calls()).as("nothing ran").isEmpty();
    }
}

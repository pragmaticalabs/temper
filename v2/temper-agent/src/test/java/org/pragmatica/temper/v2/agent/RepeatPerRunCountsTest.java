package org.pragmatica.temper.v2.agent;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;
import org.pragmatica.temper.v2.agent.adapter.RunReports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.ReportFixture.failure;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.ReportFixture.report;

/// I8 (VR2, VR5): `--repeat` runs keep their reports apart, in `runs/<i>/`, and are counted per run and in sum.
class RepeatPerRunCountsTest {
    @Test
    void eachRunIsCountedAloneAndTheSumIsTheirSum(@TempDir Path ticket) {
        var workspace = ticket.resolve("ws");
        var runs = ticket.resolve("runs");

        report(workspace, "m", "surefire", "A", 3, ok("p.A", "a()"), failure("p.A", "b()", "boom"), ok("p.A", "c()"));
        var first = RunReports.seal(workspace, runs, 1).unwrap();

        report(workspace, "m", "surefire", "A", 2, ok("p.A", "a()"), ok("p.A", "b()"));
        var second = RunReports.seal(workspace, runs, 2).unwrap();

        assertThat(first.counts().testcases()).isEqualTo(3);
        assertThat(first.counts().failed()).isEqualTo(1);
        assertThat(second.counts().testcases()).isEqualTo(2);
        assertThat(second.counts().failed()).isZero();
        assertThat(first.plus(second).counts().testcases()).isEqualTo(5);
        assertThat(first.plus(second).counts().failed()).isEqualTo(1);
    }

    @Test
    void runTwosReportsAreNotMixedIntoRunOneAndTheWorkspaceIsLeftEmpty(@TempDir Path ticket) throws Exception {
        var workspace = ticket.resolve("ws");
        var runs = ticket.resolve("runs");

        report(workspace, "m", "surefire", "A", 3, ok("p.A", "a()"), ok("p.A", "b()"), ok("p.A", "c()"));
        RunReports.seal(workspace, runs, 1).unwrap();
        report(workspace, "m", "surefire", "A", 1, ok("p.A", "a()"));
        RunReports.seal(workspace, runs, 2).unwrap();

        assertThat(ReportCounter.tally(runs.resolve("1")).unwrap().counts().testcases()).isEqualTo(3);
        assertThat(ReportCounter.tally(runs.resolve("2")).unwrap().counts().testcases()).isEqualTo(1);
        assertThat(ReportCounter.tally(workspace).unwrap().counts().testcases()).isZero();
        assertThat(Files.exists(runs.resolve("1/m/target/surefire-reports/TEST-A.xml"))).isTrue();
    }

    @Test
    void aRunThatWroteNoReportsCountsZeroNotTheRunBefore(@TempDir Path ticket) {
        var workspace = ticket.resolve("ws");
        var runs = ticket.resolve("runs");

        report(workspace, "m", "surefire", "A", 1, ok("p.A", "a()"));
        RunReports.seal(workspace, runs, 1).unwrap();
        assertThat(RunReports.seal(workspace, runs, 2).unwrap().counts().testcases()).isZero();
    }

    @Test
    void aRunIndexSealedTwiceIsRefusedNotAddedTo(@TempDir Path ticket) {
        var workspace = ticket.resolve("ws");
        var runs = ticket.resolve("runs");

        report(workspace, "m", "surefire", "A", 1, ok("p.A", "a()"));
        RunReports.seal(workspace, runs, 1).unwrap();
        report(workspace, "m", "surefire", "A", 1, ok("p.A", "a()"));
        String outcome = RunReports.seal(workspace, runs, 1).fold(cause -> cause.message(), _ -> "sealed");

        assertThat(outcome).contains("runs/1").doesNotContain("sealed");
        assertThat(ReportCounter.tally(runs.resolve("1")).unwrap().counts().testcases()).isEqualTo(1);
    }
}

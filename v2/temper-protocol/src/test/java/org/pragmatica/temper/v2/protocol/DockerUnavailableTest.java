package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;

import static org.assertj.core.api.Assertions.assertThat;

/// #414 (C-414-1 part 1): a seal whose cause names `docker-unavailable` (the agent's probe found no container could be started at the ticket's start) is never `PASSED`:
/// an `exited(0)` reads `LOST(docker-unavailable)` (rule 11) with the cause of the same name; a red exit keeps its own verdict.
class DockerUnavailableTest {
    private static final String CAUSE = "docker-unavailable; unable to start unit docker-0123abcd.scope: Interactive authentication required";

    @Test
    void anExitedZeroWithTheCause_isLost_notPassed() {
        var record = Rec.rec().cause(CAUSE).build();
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("LOST(docker-unavailable)");
        assertThat(VerdictRules.firstMatch(record).unwrap().rule()).isEqualTo(11);
        assertThat(CauseTable.cause(record, verdict).text()).isEqualTo("docker-unavailable");
    }

    @Test
    void aRedExitWithTheCause_keepsItsOwnVerdict() {
        assertThat(VerdictRules.verdict(Rec.rec().exited(1).cause(CAUSE).build()).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    @Test
    void theNameIsTheLeadingReason_notAWordInsideAnother() {
        assertThat(VerdictRules.verdict(Rec.rec().cause("bootstrap; docker-unavailable").build()).unwrap().text()).isEqualTo("PASSED");
    }

    @Test
    void anExitedZeroWithoutTheCause_staysPassed() {
        assertThat(VerdictRules.verdict(Rec.rec().build()).unwrap().text()).isEqualTo("PASSED");
    }

    /// The CLI reads LOST as exit 14, for both causes; no verdict of a not-started container is 0.
    @Test
    void theCliExitCode_isLost14_forBothCauses() {
        assertThat(ExitCodes.exitCode(VerdictRules.verdict(Rec.rec().cause(CAUSE).build()).unwrap())).isEqualTo(14);
        assertThat(ExitCodes.exitCode(VerdictRules.verdict(Rec.rec().cause("docker-probe-infra; Unable to find image").build()).unwrap())).isEqualTo(14);
    }

    @Test
    void aMissingProbeImage_isLostWithItsOwnCause() {
        var record = Rec.rec().cause("docker-probe-infra; Unable to find image 'postgres:16-alpine' locally").build();
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("LOST(docker-probe-infra)");
        assertThat(CauseTable.cause(record, verdict).text()).isEqualTo("docker-probe-infra");
    }

    /// Rule 11 sits after the run's own result: failed tests stay FAILED(tests), an all-skipped selection stays EMPTY, whatever the probe found.
    @Test
    void theRunsOwnResult_isKept_overTheDockerCause() {
        assertThat(VerdictRules.verdict(Rec.rec().testcases(3, 1).cause(CAUSE).build()).unwrap().text()).isEqualTo("FAILED(tests)");
        assertThat(VerdictRules.verdict(Rec.rec().skipped(3, 3).manifest(java.util.Set.of("A"), java.util.Set.of("A")).cause(CAUSE).build()).unwrap().text()).isEqualTo("EMPTY");
    }

    /// Merge with #436 and #438: rule 4 reads a non-zero exit with an own OOM kill, so it never reaches rule 11 and stays `FAILED(oom)`; an `exited(0)` carries
    /// no rule 4 evidence, so with the docker cause rule 11 fires first (rule 4 does not match it). A `deps-unresolved` cause names a red verdict only: on an `exited(0)` it changes nothing.
    @Test
    void anOwnOomKillUnderANonZeroExit_staysFailedOom_andAnExitedZeroWithTheCauseIsLost() {
        var oom = Rec.rec().exited(1).window(WindowKills.OWN).ownOomKill(1).cause(CAUSE).build();
        var zero = Rec.rec().window(WindowKills.OWN).ownOomKill(1).cause(CAUSE).build();

        assertThat(VerdictRules.firstMatch(oom).unwrap().rule()).isEqualTo(4);
        assertThat(VerdictRules.verdict(oom).unwrap().text()).isEqualTo("FAILED(oom)");
        assertThat(VerdictRules.firstMatch(zero).unwrap().rule()).isEqualTo(11);
        assertThat(VerdictRules.verdict(zero).unwrap().text()).isEqualTo("LOST(docker-unavailable)");
        assertThat(VerdictRules.verdict(Rec.rec().cause("deps-unresolved; x").build()).unwrap().text()).isEqualTo("PASSED");
    }
}

package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.temper.v2.protocol.record.MutateBlock;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// #436 (C-436-1): a unit that exited non-zero while its own subtree recorded an OOM kill (window `own`, `own_oom_kill > 0`) lost a child to
/// the run's own limit (a surefire fork, a compiler): that is `FAILED(oom)` with cause `oom-own`, whether or not testcases ran, for a build and
/// for a mutate control (rc 16) alike. Without an own kill, or with a window that is not the run's own, the record reads as before.
class OwnOomExitedIsNotProductTest {
    private static MutateBlock noRows() {
        return MutateBlock.mutateBlock(List.of()).unwrap();
    }

    private static TicketRecord control(WindowKills window, long kills, int testcases, int failed) {
        return Rec.rec().spec(Specs.mutate()).exited(16).window(window).ownOomKill(kills).testcases(testcases, failed).mutate(noRows()).build();
    }

    private static TicketRecord build(WindowKills window, long kills, int testcases, int failed) {
        return Rec.rec().exited(1).window(window).ownOomKill(kills).testcases(testcases, failed).build();
    }

    private static void assertOwnOom(TicketRecord record) {
        var verdict = VerdictRules.verdict(record).unwrap();

        assertThat(verdict.text()).isEqualTo("FAILED(oom)");
        assertThat(CauseTable.cause(record, verdict)).isEqualTo(TicketCause.OOM_OWN);
    }

    @Test
    void aMutateControlExited16WithAnOwnKillAndNoTestcases_isFailedOomOwn() {
        assertOwnOom(control(WindowKills.OWN, 1, 0, 0));
    }

    @Test
    void aMutateControlExited16WithAnOwnKillAndFailedTestcases_isFailedOomOwn() {
        assertOwnOom(control(WindowKills.OWN, 1, 40, 3));
    }

    @Test
    void aBuildExitedNonZeroWithAnOwnKillAndNoTestcases_isFailedOomOwn() {
        assertOwnOom(build(WindowKills.OWN, 1, 0, 0));
    }

    @Test
    void aBuildExitedNonZeroWithAnOwnKillAndFailedTestcases_isFailedOomOwn() {
        assertOwnOom(build(WindowKills.OWN, 1, 40, 3));
    }

    @Test
    void withoutAnOwnKill_theRecordsReadAsBefore() {
        assertThat(VerdictRules.verdict(control(WindowKills.OWN, 0, 0, 0)).unwrap().text()).isEqualTo("FAILED(control-red)");
        assertThat(VerdictRules.verdict(control(WindowKills.NONE, 0, 0, 0)).unwrap().text()).isEqualTo("FAILED(control-red)");
        assertThat(VerdictRules.verdict(build(WindowKills.OWN, 0, 0, 0)).unwrap().text()).isEqualTo("FAILED(rc)");
        assertThat(VerdictRules.verdict(build(WindowKills.OWN, 0, 40, 3)).unwrap().text()).isEqualTo("FAILED(tests)");
    }

    @Test
    void aKillThatIsNotTheRunsOwnWindow_staysOnRule3OrAsBefore() {
        assertThat(VerdictRules.verdict(control(WindowKills.HOST_OOM, 1, 0, 0)).unwrap().text()).isEqualTo("LOST(host-oom)");
        assertThat(VerdictRules.verdict(build(WindowKills.QUEUE_OOM, 1, 40, 3)).unwrap().text()).isEqualTo("LOST(queue-oom)");
        assertThat(VerdictRules.verdict(control(WindowKills.OTHER, 1, 0, 0)).unwrap().text()).isEqualTo("FAILED(control-red)");
        assertThat(VerdictRules.verdict(build(WindowKills.OTHER, 1, 0, 0)).unwrap().text()).isEqualTo("FAILED(rc)");
    }

    @Test
    void aHostWideKillWithNoOwnKill_neverTripsTheRule_forBuildAndMutateControl() {
        for (var window : List.of(WindowKills.NONE, WindowKills.OWN, WindowKills.OTHER)) {
            var control = Rec.rec().spec(Specs.mutate()).exited(16).window(window).vmstatOomKill(1).testcases(0, 0).mutate(noRows()).build();
            var build = Rec.rec().exited(1).window(window).vmstatOomKill(1).testcases(40, 3).build();

            assertThat(VerdictRules.verdict(control).unwrap().text()).as(window + " control").isEqualTo("FAILED(control-red)");
            assertThat(VerdictRules.verdict(build).unwrap().text()).as(window + " build").isEqualTo("FAILED(tests)");
        }
    }

    /// #577: a test fork killed at the run's limit leaves a zero exit when Maven is told to ignore failures: a build or a mutate that lost a
    /// child to its own limit is `FAILED(oom)`, with or without testcases that failed, never a test result.
    private static TicketRecord exitedZero(Spec spec, int testcases, int failed) {
        return Rec.rec().spec(spec).window(WindowKills.OWN).ownOomKill(1).testcases(testcases, failed).build();
    }

    @Test
    void aBuildExitedZeroWithAnOwnKill_isFailedOomOwn() {
        assertOwnOom(exitedZero(Specs.buildVerify(), 40, 0));
        assertOwnOom(exitedZero(Specs.buildVerify(), 40, 3));
        assertOwnOom(exitedZero(Specs.buildVerify(), 0, 0));
    }

    @Test
    void aMutateExitedZeroWithAnOwnKill_isFailedOomOwn() {
        assertOwnOom(exitedZero(Specs.mutate(), 40, 0));
        assertOwnOom(exitedZero(Specs.mutate(), 40, 3));
    }

    @Test
    void anExecOrAnUnknownSpecExitedZeroAfterAnOwnKill_isNotFailedOom() {
        assertThat(VerdictRules.verdict(exitedZero(Specs.execVerify(), 40, 0)).unwrap().text()).isEqualTo("PASSED");
        assertThat(VerdictRules.verdict(Rec.rec().window(WindowKills.OWN).ownOomKill(1).build()).unwrap().text()).isEqualTo("PASSED");
    }

    @Test
    void aZeroExitWithoutAnOwnKill_isNotFailedOom() {
        var record = Rec.rec().spec(Specs.buildVerify()).window(WindowKills.OWN).ownOomKill(0).build();
        var hostWide = Rec.rec().spec(Specs.buildVerify()).window(WindowKills.HOST_OOM).ownOomKill(0).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("PASSED");
        assertThat(VerdictRules.verdict(hostWide).unwrap().text()).as("the kill was not inside this run").isEqualTo("PASSED");
    }

    /// #577: a kill inside a build or a mutate that its own limit does not explain loses the run, whatever exit 0 says; a kill of unknown origin (`none`, `unreadable`) does not blame the host.
    @ParameterizedTest
    @CsvSource({"DOCKER_RESTART,LOST(docker-restart)", "HOST_OOM,LOST(host-oom)", "OOMD,LOST(oomd)", "STANDING_OOM,LOST(standing-oom)",
                "QUEUE_OOM,LOST(queue-oom)", "OTHER,LOST(host-oom)", "NONE,LOST(signal)", "UNREADABLE,LOST(signal)"})
    void aZeroExitWithAKillInsideThatIsNotTheRunsOwn_isLost(WindowKills window, String verdict) {
        for (var spec : List.of(Specs.buildVerify(), Specs.mutate())) {
            assertThat(VerdictRules.verdict(Rec.rec().spec(spec).window(window).ownOomKill(1).build()).unwrap().text()).isEqualTo(verdict);
        }

        var exec = Rec.rec().spec(Specs.execVerify()).window(window).ownOomKill(1).build();
        assertThat(VerdictRules.verdict(exec).unwrap().text()).as("an exec keeps its exit 0").isEqualTo("PASSED");
    }

    @Test
    void aZeroExitWithAFailedTestAndAKillThatNoWindowExplains_keepsItsTestResult() {
        var record = Rec.rec().spec(Specs.buildVerify()).window(WindowKills.OTHER).ownOomKill(1).testcases(40, 3).build();

        assertThat(VerdictRules.verdict(record).unwrap().text()).isEqualTo("FAILED(tests)");
    }
}

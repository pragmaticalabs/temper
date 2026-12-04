package org.pragmatica.temper.v2.cli.github;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.gate.GateDecision;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.BASE;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H1;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H2;
import static org.pragmatica.temper.v2.cli.github.Gates.*;

/// Every way the reads can say no, each its own reason; a draft is not one (G5: the enqueue readies it after a GO), and an empty required
/// read is a NO, never a vacuous GO (G6, LEVEL A).
class GateReadsTest {
    private static GateDecision with(PullView pull, RequiredChecks checks) {
        return decide(H1, Option.some(row(PR, H1, AcceptVerdict.ACCEPT)), pull, checks);
    }

    private static PullView open() {
        return pull(PullState.OPEN, BASE, H1, false);
    }

    @Test
    void closedUnmerged_isNo() {
        assertThat(reasons(with(pull(PullState.CLOSED, BASE, H1, false), new RequiredChecks.Green(2)))).containsExactly("pull-not-open");
    }

    @Test
    void merged_isNo() {
        assertThat(reasons(with(pull(PullState.MERGED, BASE, H1, false), new RequiredChecks.Green(2)))).containsExactly("pull-not-open");
    }

    @Test
    void anotherBase_isNo() {
        assertThat(reasons(with(pull(PullState.OPEN, "main", H1, false), new RequiredChecks.Green(2)))).containsExactly("wrong-base");
    }

    @Test
    void headIsNotTheSha_isNo() {
        assertThat(reasons(with(pull(PullState.OPEN, BASE, H2, false), new RequiredChecks.Green(2)))).containsExactly("head-moved");
    }

    @Test
    void pendingChecks_isNo() {
        assertThat(reasons(with(open(), new RequiredChecks.Pending(List.of("build"))))).containsExactly("checks-pending");
    }

    @Test
    void redChecks_isNo() {
        assertThat(reasons(with(open(), new RequiredChecks.Red(List.of("build:failure"))))).containsExactly("checks-red");
    }

    @Test
    void noRequiredChecks_isNo_neverAVacuousGo() {
        var decision = with(open(), new RequiredChecks.NoneRequired());

        assertThat(decision).isNotInstanceOf(GateDecision.Go.class);
        assertThat(reasons(decision)).containsExactly("no-required-checks");
    }

    @Test
    void aDraftOtherwiseReady_isGo_theEnqueueReadiesIt() {
        assertThat(with(pull(PullState.OPEN, BASE, H1, true), new RequiredChecks.Green(2))).isInstanceOf(GateDecision.Go.class);
    }

    @Test
    void severalFailures_areAllListed() {
        var decision = decide(H1, Option.none(), pull(PullState.CLOSED, "main", H2, false), new RequiredChecks.Red(List.of("build:failure")));

        assertThat(reasons(decision)).containsExactlyInAnyOrder("no-accept-at-sha", "pull-not-open", "wrong-base", "head-moved", "checks-red");
    }
}

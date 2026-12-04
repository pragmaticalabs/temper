package org.pragmatica.temper.v2.cli.github;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.gate.GateDecision;
import org.pragmatica.temper.v2.protocol.accept.AcceptVerdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.github.GhWorld.BASE;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H1;
import static org.pragmatica.temper.v2.cli.github.GhWorld.H2;
import static org.pragmatica.temper.v2.cli.github.Gates.*;

/// A GO needs an ACCEPT row for this pull request at exactly the sha gated (LEVEL A, S7 WP3): a row at an older head, a REJECT at the
/// sha or a row of another pull request at the sha is a NO, whatever the controller sent back.
class GoNeedsAcceptAtShaTest {
    @Test
    void acceptAtTheSha_greenChecks_headIsTheSha_openOnBase_isGo() {
        assertThat(goes()).isInstanceOf(GateDecision.Go.class);
    }

    @Test
    void noRowAtAll_isNo_noAcceptAtSha() {
        var decision = decide(H1, Option.none(), pull(PullState.OPEN, BASE, H1, false), new RequiredChecks.Green(2));

        assertThat(reasons(decision)).containsExactly("no-accept-at-sha");
    }

    @Test
    void aRowAtAnOlderHead_isNo_noAcceptAtSha() {
        var decision = decide(H1, Option.some(row(PR, H2, AcceptVerdict.ACCEPT)), pull(PullState.OPEN, BASE, H1, false), new RequiredChecks.Green(2));

        assertThat(reasons(decision)).containsExactly("no-accept-at-sha");
    }

    @Test
    void aRowOfAnotherPullRequestAtTheSha_isNo_noAcceptAtSha() {
        var decision = decide(H1, Option.some(row(8, H1, AcceptVerdict.ACCEPT)), pull(PullState.OPEN, BASE, H1, false), new RequiredChecks.Green(2));

        assertThat(reasons(decision)).containsExactly("no-accept-at-sha");
    }

    @Test
    void aRejectAtTheSha_isNo_rejectedAtSha() {
        var decision = decide(H1, Option.some(row(PR, H1, AcceptVerdict.REJECT)), pull(PullState.OPEN, BASE, H1, false), new RequiredChecks.Green(2));

        assertThat(reasons(decision)).containsExactly("rejected-at-sha");
    }
}

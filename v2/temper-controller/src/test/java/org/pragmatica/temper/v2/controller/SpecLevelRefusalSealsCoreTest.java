package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Refused;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #407 (T-407-1): a spec-level refusal (`RefusalReason.specLevel`) seals `REFUSED(reason)` instead of returning the row to `WAITING`, because every eligible host would
/// refuse the spec the same way; a host-level refusal still re-queues. The fixture spec has no run deadline, the spec the CLI now refuses and a client that bypasses it can still send.
class SpecLevelRefusalSealsCoreTest {
    private final Host h1 = active("h1", 10, 1, 0);
    private final Fleet fleet = Fleet.fleet(List.of(h1));

    private Answered round(Ticket row, String reason, long nowAfterT0) {
        var body = poll(1, 10, 10, List.of(), List.of(), List.of(Refused.refused(row.id(), reason)), List.of());
        return (Answered) PollRound.round(h1, body, List.of(row), fleet, clock(0, nowAfterT0));
    }

    @Test
    void aSpecWithoutRunDeadline_refusedNoRunDeadline_sealsRefusedInTheSameRound_andIsNeverOfferedAgain() {
        var round = round(offered("t00000000001", "h1", 1, 1, 0), "no-run-deadline", 5);

        assertThat(round.changed()).hasSize(1);
        assertThat(round.changed().getFirst().state()).isEqualTo(Sealed.sealed(Verdict.Refused.refused(RefusalReason.NO_RUN_DEADLINE), at(5)));
        assertThat(round.admission().offers()).as("the offers of the round").isEmpty();
    }

    @Test
    void noTicketStaysOfferedOrWaiting_acrossRepeatedSpecLevelRefusals() {
        var row = offered("t00000000001", "h1", 1, 1, 0);

        for (var reason : RefusalReason.values()) {
            if (reason.specLevel()) {
                var sealed = row.refusedBy(host("h1"), 1, reason.text(), "v1", at(5));

                assertThat(sealed.state()).as(reason.text()).isEqualTo(Sealed.sealed(Verdict.Refused.refused(reason), at(5)));
            }
        }
        var current = row;

        for (int cycle = 0; cycle < 5; cycle++) {
            current = current.refusedBy(host("h1"), 1, "raw-selector", "v1", at(5 + cycle));
            assertThat(current.state()).as("cycle " + cycle).isInstanceOf(Sealed.class);
        }
    }

    @Test
    void aHostLevelRefusal_stillReturnsTheRowToWaiting() {
        var row = offered("t00000000001", "h1", 1, 1, 0);

        for (var reason : RefusalReason.values()) {
            if (!reason.specLevel()) {
                assertThat(row.refusedBy(host("h1"), 1, reason.text(), "v1", at(5)).state()).as(reason.text()).isEqualTo(Waiting.waitingAfterRefusal(reason.text(), at(5)));
            }
        }
        assertThat(row.refusedBy(host("h1"), 1, "no-room", "v1", at(5)).state()).as("a reason the table does not know").isEqualTo(Waiting.waitingAfterRefusal("no-room", at(5)));
    }

    @Test
    void theClassification_namesNoRunDeadlineAndTheSubmitSideReasonsSpecLevel() {
        assertThat(RefusalReason.NO_RUN_DEADLINE.specLevel()).isTrue();
        assertThat(RefusalReason.RUN_DEADLINE_OVER_MAX.specLevel()).as("version-bound (C-352b), sealed by the all-hosts walk, not at the first refusal").isFalse();
        assertThat(RefusalReason.NET_ISOLATED_UNSUPPORTED.specLevel()).isFalse();
        assertThat(RefusalReason.OVER_HEADROOM.specLevel()).isFalse();
        assertThat(RefusalReason.AGENT_FAILED.specLevel()).isFalse();
    }

    @Test
    void aRefusalOfAnEpochThatIsNotTheOffers_leavesTheRowOffered() {
        var row = offered("t00000000001", "h1", 1, 1, 0);

        assertThat(row.refusedBy(host("h1"), 2, "no-run-deadline", "v1", at(5)).state()).isInstanceOf(Offered.class);
    }
}

package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #329, the cancel cells of an accepted job and of a granted job with no unit: the agent drops such a job at the cancel (it has no unit to stop and no record to write) and lists it under
/// `unknown[]` of its next poll, because its directory holds no entry. The row that asked for the cancel is `SEALED(CANCELLED)`, not `LOST(agent-unknown)`; a row nobody cancelled stays
/// `LOST(agent-unknown)` (IB2). A row of another host or epoch is untouched.
class CancelledRowReportedUnknownSealsCancelledCoreTest {
    @Test
    void aRunningRowWithACancelRequested_reportedUnknown_sealsCancelled() {
        var cancelled = running("t00000000001", "h1", 1).cancelledByRole(at(3)).unwrap();

        assertThat(cancelled.unknownTo(host("h1"), 1, at(4)).state()).isEqualTo(sealedWith(Verdict.Cancelled.cancelled(), at(4), TicketCause.CANCELLED));
    }

    @Test
    void aRunningRowNobodyCancelled_reportedUnknown_staysLostAgentUnknown() {
        assertThat(running("t00000000001", "h1", 1).unknownTo(host("h1"), 1, at(4)).state())
            .isEqualTo(sealedWith(Verdict.Lost.lost(LostReason.AGENT_UNKNOWN), at(4), TicketCause.ORPHANED));
    }

    @Test
    void aCancelledRowOfAnotherEpoch_isLeftAlone() {
        var cancelled = running("t00000000001", "h1", 1).cancelledByRole(at(3)).unwrap();

        assertThat(cancelled.unknownTo(host("h1"), 2, at(4))).isEqualTo(cancelled);
    }
}

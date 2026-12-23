package org.pragmatica.temper.v2.controller;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;


/// temper#567 2b, requirement 5: a preparation the agent could not make (a killed git, a damaged mirror) is sealed `LOST(start-failed)`;
/// the controller books it again once.
class RebookStartFailedCoreTest {
    @Test
    void aStartThatFailed_isBookedAgain() {
        var ticket = waiting("t00000000001", 0, 2);
        var record = TicketRecord.ticketRecord(id("t00000000001"), Option.none(), "h1", 1, "v1", at(0), Option.some(at(1)), Option.some(at(2)),
                                               Option.some(at(3)), Option.none(), Exit.Lost.lost(LostReason.START_FAILED), Option.none(), false,
                                               WindowKills.NONE, WindowDeltas.quiet(), Counts.none(), ManifestResult.unspecified(), Summary.empty(),
                                               Option.none(), Option.none(), Option.none(), Option.none(), Option.none(), Option.none(),
                                               Option.none(), Option.none(), Option.none())
                                 .unwrap();

        var sealed = Rebooks.causeOf(ticket, record).unwrap();

        assertThat(sealed.cause()).isEqualTo(TicketCause.ORPHANED);
        assertThat(Rebooks.replacing(ticket, sealed, Option.some(host("h1")), at(4)).isPresent()).isTrue();
    }
}

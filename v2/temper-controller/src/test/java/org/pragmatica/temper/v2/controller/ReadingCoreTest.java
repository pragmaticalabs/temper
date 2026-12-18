package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.ControllerError.RecordMissing;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// VR1 and VR9 on read (S3.md "VerdictServedBesideRecordTest", "CauseServedBesideVerdictTest"). Breaking input: every row state
/// read with the protocol's two functions: an ingested record answers its verdict and cause, a controller seal answers the
/// verdict in its row, a running ticket on a silent host answers `RUNNING(host-silent)` with cause `host-silent`, and a live
/// ticket answers neither. The Terra ITs of the same names serve the same through HTTP.
class ReadingCoreTest {
    private static final Fleet FLEET = Fleet.fleet(List.of(active("h1", 100, 1, 0)));

    private static TicketRecord record(Exit exit, Option<Integer> rc, Option<Long> diskFreeEnd) {
        return TicketRecord.ticketRecord(id("t00000000001"),
                                         Option.none(),
                                         "h1",
                                         1,
                                         "v1",
                                         at(0),
                                         Option.some(at(1)),
                                         Option.some(at(2)),
                                         Option.some(at(3)),
                                         diskFreeEnd,
                                         exit,
                                         rc,
                                         false,
                                         WindowKills.NONE,
                                         WindowDeltas.quiet(),
                                         Counts.none(),
                                         ManifestResult.unspecified(),
                                         Summary.empty(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none(),
                                         Option.none())
                           .unwrap();
    }

    private static Ticket ingested() {
        return Ticket.ticket(submission("t00000000001", 0, 1, 0, 3600), 1, TicketState.Ingested.ingested("hash", at(3)));
    }

    @Test
    void ingestedPassedRecord_isServedPassedWithCauseNone() {
        var served = Reading.served(ingested(),
                                    Option.some(record(Exit.Exited.exited(0), Option.some(0), Option.none())),
                                    FLEET,
                                    clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.NONE));
    }

    @Test
    void ingestedLostRecord_isServedLostWithTheInfrastructureCause() {
        var served = Reading.served(ingested(),
                                    Option.some(record(Exit.Lost.lost(LostReason.UNIT_VANISHED), Option.none(), Option.none())),
                                    FLEET,
                                    clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Lost.lost(LostReason.UNIT_VANISHED)));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.ORPHANED));
    }

    @Test
    void ingestedRedRecord_withLowDiskAtTheEnd_isServedDisk_andWithRoomProduct() {
        var low = Reading.served(ingested(),
                                 Option.some(record(Exit.Exited.exited(1), Option.some(1), Option.some(100L << 20))),
                                 FLEET,
                                 clock(0, 10)).unwrap();
        var roomy = Reading.served(ingested(),
                                   Option.some(record(Exit.Exited.exited(1), Option.some(1), Option.some(100L << 30))),
                                   FLEET,
                                   clock(0, 10)).unwrap();

        assertThat(low.cause()).isEqualTo(Option.some(TicketCause.DISK));
        assertThat(roomy.cause()).isEqualTo(Option.some(TicketCause.PRODUCT));
        assertThat(low.verdict()).isEqualTo(roomy.verdict());
    }

    @Test
    void ingestedRowWithoutItsRecord_isAFailure_neverAGuessedVerdict() {
        var served = Reading.served(ingested(), Option.none(), FLEET, clock(0, 10));

        String outcome = served.fold(cause -> cause.message(), _ -> "a verdict was invented");

        assertThat(outcome).isEqualTo(RecordMissing.recordMissing(id("t00000000001")).message());
    }

    @Test
    void controllerSeals_areServedTheirVerdictAndCause() {
        var cancelled = waiting("t00000000001", 0, 1).cancelledByRole(at(5)).unwrap();
        var expired = waiting("t00000000002", 0, 1).lapsed(clock(0, 4000));

        var cancelledServed = Reading.served(cancelled, Option.none(), FLEET, clock(0, 10)).unwrap();
        var expiredServed = Reading.served(expired, Option.none(), FLEET, clock(0, 4000)).unwrap();

        assertThat(cancelledServed.verdict()).isEqualTo(Option.some(Verdict.Cancelled.cancelled()));
        assertThat(cancelledServed.cause()).isEqualTo(Option.some(TicketCause.CANCELLED));
        assertThat(expiredServed.verdict()).isEqualTo(Option.some(Verdict.Expired.expired()));
        assertThat(expiredServed.cause()).isEqualTo(Option.some(TicketCause.EXPIRED));
    }

    @Test
    void runningTicketOnASilentHost_isServedHostSilent_andOnALiveHostNeither() {
        var running = running("t00000000001", "h1", 1);

        var silent = Reading.served(running, Option.none(), FLEET, clock(0, 100)).unwrap();
        var alive = Reading.served(running, Option.none(), FLEET, clock(0, 30)).unwrap();

        assertThat(silent.verdict()).isEqualTo(Option.some(Verdict.Running.running("agent-silent")));
        assertThat(silent.cause()).isEqualTo(Option.some(TicketCause.HOST_SILENT));
        assertThat(alive).isEqualTo(Reading.Served.unfinished());
    }

    @Test
    void waitingAndOfferedTickets_areServedNeitherVerdictNorCause() {
        assertThat(Reading.served(waiting("t00000000001", 0, 1), Option.none(), FLEET, clock(0, 10)).unwrap())
                .isEqualTo(Reading.Served.unfinished());
        assertThat(Reading.served(offered("t00000000002", "h1", 1, 1, 0), Option.none(), FLEET, clock(0, 10)).unwrap())
                .isEqualTo(Reading.Served.unfinished());
    }

    @Test
    void refusedSubmit_isServedRefusedWithItsReasonAndTheRefusedCause() {
        var served = Reading.refused(id("t00000000001"), RefusalReason.WHITESPACE_ARGUMENT, at(5)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Refused.refused(RefusalReason.WHITESPACE_ARGUMENT)));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.REFUSED));
    }
}

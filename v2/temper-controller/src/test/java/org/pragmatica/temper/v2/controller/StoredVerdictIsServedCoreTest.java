package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.protocol.record.Counts;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ManifestResult;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #445 and #461: the verdict of an ingested ticket is the one stored at its seal, read under the rules version it was stored with; a
/// re-derivation under the current rules never replaces it. Breaking input: a record the current rules read as `PASSED`, stored as `FAILED(tests)`
/// under an older version, is served `FAILED(tests)`; an upload carries the verdict the seal computed, and one stored `UNDECIDED` is served so.
class StoredVerdictIsServedCoreTest {
    private static final Fleet FLEET = Fleet.fleet(List.of(active("h1", 100, 1, 0)));

    private static TicketRecord greenRecord() {
        return TicketRecord.ticketRecord(id("t00000000001"),
                                         Option.none(),
                                         "h1",
                                         1,
                                         "v1",
                                         at(0),
                                         Option.some(at(1)),
                                         Option.some(at(2)),
                                         Option.some(at(3)),
                                         Option.none(),
                                         Exit.Exited.exited(0),
                                         Option.some(0),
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

    private static Ticket ingested(StoredVerdict stored) {
        return Ticket.ticket(submission("t00000000001", 0, 1, 0, 3600), 1, Ingested.ingested("hash", at(3), stored));
    }

    @Test
    void ingestedUnderAnOlderVersion_isServedItsStoredVerdict_notTheCurrentRulesReading() {
        var older = StoredVerdict.storedVerdict(Verdict.Failed.failed(FailureKind.TESTS), VerdictRules.VERDICT_RULES_VERSION - 1);

        var served = Reading.served(ingested(older), Option.some(greenRecord()), FLEET, clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Failed.failed(FailureKind.TESTS)));
    }

    @Test
    void ingestedUndecided_isServedUndecidedWithTheUndecidedCause() {
        var undecided = StoredVerdict.storedVerdict(Verdict.Undecided.undecided(), VerdictRules.VERDICT_RULES_VERSION);

        var served = Reading.served(ingested(undecided), Option.some(greenRecord()), FLEET, clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Undecided.undecided()));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.UNDECIDED));
    }

    @Test
    void upload_storesTheVerdictItWasGiven() {
        var stored = StoredVerdict.storedVerdict(Verdict.Undecided.undecided(), 3);

        var ticket = running("t00000000001", "h1", 1).uploaded(host("h1"), 1, "hash", stored, at(9)).unwrap().ticket();

        assertThat(ticket.state()).isEqualTo(Ingested.ingested("hash", at(9), stored));
    }
}

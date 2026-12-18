package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.StoredSeal;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// C-445-1 in the core: a verdict is a fact of its seal. Failing input: a ticket sealed under rules version 1 whose record derives differently under the current rules. The read serves the stored verdict and the
/// stored cause (neither derived again), and the current derivation apart, labelled, only where it differs; a row with no stored seal is served re-derived, labelled; the seals are written when the ticket is
/// sealed. The Terra IT of the same input is `StoredVerdictServedHttpTest`.
class StoredVerdictCoreTest {
    private static final Fleet FLEET = Fleet.fleet(List.of(active("h1", 100, 1, 0)));
    private static final String ID = "t00000000001";

    private static TicketRecord refusedRecord() {
        return TicketRecord.refused(id(ID), SpecError.Refused.refused(RefusalReason.NO_PHASE_OR_GOAL), "", at(0));
    }

    private static Ticket ingestedWith(Option<StoredSeal> seal) {
        return Ticket.ticket(submission(ID, 0, 1, 0, 3600), 1, Ingested.ingested("hash", at(3), seal));
    }

    private static StoredSeal sealedUnder(int version) {
        return StoredSeal.storedSeal(StoredVerdict.storedVerdict(Verdict.Passed.passed(), version), TicketCause.ORPHANED);
    }

    @Test
    void aTicketSealedUnderAnotherVersion_isServedItsStoredVerdictAndCause_andTheCurrentDerivationApart() {
        var served = Reading.served(ingestedWith(Option.some(sealedUnder(1))), Option.some(refusedRecord()), FLEET, clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.ORPHANED));
        assertThat(served.rederived().map(shown -> shown.verdict())).isEqualTo(Option.some(Verdict.Refused.refused(RefusalReason.NO_PHASE_OR_GOAL)));
        assertThat(served.rederived().map(shown -> shown.rulesVersion())).isEqualTo(Option.some(VerdictRules.VERDICT_RULES_VERSION));
    }

    @Test
    void aStoredSeal_needsNoRecordToBeServed() {
        var served = Reading.served(ingestedWith(Option.some(sealedUnder(1))), Option.none(), FLEET, clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
        assertThat(served.rederived()).isEqualTo(Option.none());
    }

    @Test
    void aStoredSealOfTheCurrentVersion_isServedWithNoRederived() {
        var served = Reading.served(ingestedWith(Option.some(sealedUnder(VerdictRules.VERDICT_RULES_VERSION))),
                                    Option.some(refusedRecord()),
                                    FLEET,
                                    clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Passed.passed()));
        assertThat(served.rederived()).isEqualTo(Option.none());
    }

    @Test
    void aStoredSealOfAnotherVersionThatDerivesTheSame_isServedWithNoRederived() {
        var same = StoredSeal.storedSeal(StoredVerdict.storedVerdict(Verdict.Refused.refused(RefusalReason.NO_PHASE_OR_GOAL), 1), TicketCause.REFUSED);

        var served = Reading.served(ingestedWith(Option.some(same)), Option.some(refusedRecord()), FLEET, clock(0, 10)).unwrap();

        assertThat(served.rederived()).isEqualTo(Option.none());
    }

    @Test
    void aRowWithNoStoredSeal_isServedReDerived_andLabelledWithTheCurrentVersion() {
        var served = Reading.served(ingestedWith(Option.none()), Option.some(refusedRecord()), FLEET, clock(0, 10)).unwrap();
        var derived = Verdict.Refused.refused(RefusalReason.NO_PHASE_OR_GOAL);

        assertThat(served.verdict()).isEqualTo(Option.some(derived));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.REFUSED));
        assertThat(served.rederived().map(shown -> shown.verdict())).isEqualTo(Option.some(derived));
        assertThat(served.rederived().map(shown -> shown.rulesVersion())).isEqualTo(Option.some(VerdictRules.VERDICT_RULES_VERSION));
    }

    @Test
    void aControllerSeal_storesItsVersionAndCause_andIsServedThem() {
        var cancelled = waiting(ID, 0, 1).cancelledByRole(at(5)).unwrap();

        var stored = ((Sealed) cancelled.state()).seal();

        assertThat(stored.map(seal -> seal.verdict().verdictRulesVersion())).isEqualTo(Option.some(VerdictRules.VERDICT_RULES_VERSION));
        assertThat(stored.map(seal -> seal.cause())).isEqualTo(Option.some(TicketCause.CANCELLED));
        assertThat(Reading.served(cancelled, Option.none(), FLEET, clock(0, 10)).unwrap().rederived()).isEqualTo(Option.none());
    }

    @Test
    void aControllerSealStoredBeforeSealsWere_isServedItsVerdict_withTheCauseDerived() {
        var legacy = Ticket.ticket(submission(ID, 0, 1, 0, 3600), 1, Sealed.sealed(Verdict.Cancelled.cancelled(), at(5)));

        var served = Reading.served(legacy, Option.none(), FLEET, clock(0, 10)).unwrap();

        assertThat(served.verdict()).isEqualTo(Option.some(Verdict.Cancelled.cancelled()));
        assertThat(served.cause()).isEqualTo(Option.some(TicketCause.CANCELLED));
    }

    @Test
    void sealedAs_storesTheSealOnAnIngestedRow_andLeavesAnyOtherRowAlone() {
        var seal = sealedUnder(VerdictRules.VERDICT_RULES_VERSION);

        assertThat(((Ingested) ingestedWith(Option.none()).sealedAs(seal).state()).seal()).isEqualTo(Option.some(seal));
        assertThat(waiting(ID, 0, 1).sealedAs(seal).state()).isEqualTo(waiting(ID, 0, 1).state());
    }

    @Test
    void aRefusedSubmit_isServedWhatTheTablesSayOfItsRefusedRecord_forEveryReason() {
        for (var reason : RefusalReason.values()) {
            var record = TicketRecord.refused(id(ID), SpecError.Refused.refused(reason), "", at(0));
            var verdict = VerdictRules.verdict(record).unwrap();

            var served = Reading.refused(reason).unwrap();

            assertThat(served.verdict()).as(reason.text()).isEqualTo(Option.some(verdict));
            assertThat(served.cause()).as(reason.text()).isEqualTo(Option.some(CauseTable.cause(record, verdict)));
        }
    }
}

package org.pragmatica.temper.v2.protocol.verdict;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// What a seal writes once and every read returns (C-445-1): the verdict with the rules version it was derived under, and the cause. A read never derives these
/// again; the live rule tables are called here, at seal, and in the named re-derive view of the controller, nowhere else (`LiveDeriverArchTest`).
public record StoredSeal(StoredVerdict verdict, TicketCause cause) {
    public StoredSeal(StoredVerdict verdict, TicketCause cause) {
        this.verdict = verdict;
        this.cause = cause;
        Components.nonNull(this);
    }

    public static StoredSeal storedSeal(StoredVerdict verdict, TicketCause cause) {
        return new StoredSeal(verdict, cause);
    }

    /// The seal of an agent's record, derived once under the current rules version.
    public static Result<StoredSeal> sealingRecord(TicketRecord record) {
        return VerdictRules.stored(record).map(stored -> storedSeal(stored,
                                                                    CauseTable.cause(record, stored.verdict())));
    }

    /// The seal of a verdict the controller itself writes (`REFUSED`, `CANCELLED`, `EXPIRED`, `LOST`). MARKED GUESS: `CauseTable.cause` takes a record, and a controller seal has none from an agent;
    /// the table reads a record only for `diskFreeEnd` of a red run verdict, which none of these is, so the stand-in refused record built from the ticket's id and submit time is never read.
    public static StoredSeal sealingVerdict(Verdict verdict, TicketId id, UtcInstant submittedAt) {
        var standIn = TicketRecord.refused(id,
                                           SpecError.Refused.refused(RefusalReason.NO_PHASE_OR_GOAL),
                                           "",
                                           submittedAt);

        return storedSeal(StoredVerdict.storedVerdict(verdict, VerdictRules.VERDICT_RULES_VERSION),
                          CauseTable.cause(standIn, verdict));
    }
}

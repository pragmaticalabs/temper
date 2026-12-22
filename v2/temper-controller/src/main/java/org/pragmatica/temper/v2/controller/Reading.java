package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.RecordMissing;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;


/// VR1 and VR9, on read: the verdict and the cause a ticket is served with, computed from its row (and its record, once
/// ingested) by the protocol's two functions. `INGESTED` is the verdict stored at its seal (#445; `VerdictRules.verdict` of the record only for a row that stored none);
/// a controller seal (`REFUSED`, `CANCELLED`, `EXPIRED`, `LOST(agent-unknown | host-retired)`) is the verdict in the row; a
/// `RUNNING` ticket whose lease's host is silent is `RUNNING(host-silent: <cause>)` (IB5) with cause `host-silent`; every other
/// live ticket has neither (VR9: a class for every sealed ticket and every live host-silent one).
/// MARKED GUESS: `CauseTable.cause` takes a record. A ticket with no record from an agent (a controller seal, a live
/// host-silent one) is given a stand-in with no facts; the table reads a record only for `diskFreeEnd`, and only for a red run
/// verdict, which neither of those is, so the stand-in is never read.
public sealed interface Reading {
    /// The verdict and the cause served beside a ticket; both are present or both absent.
    record Served(Option<Verdict> verdict, Option<TicketCause> cause) {
        public static Served served(Verdict verdict, TicketCause cause) {
            return new Served(Option.some(verdict), Option.some(cause));
        }

        public static Served unfinished() {
            return new Served(Option.none(), Option.none());
        }
    }

    /// `record` is the row's stored record, when the `records` table holds one.
    static Result<Served> served(Ticket ticket, Option<TicketRecord> record, Fleet fleet, ReadClock clock) {
        return switch (ticket.state()) {
            case Ingested ingested -> record.toResult(RecordMissing.recordMissing(ticket.id())).flatMap(found -> ofIngested(ingested,
                                                                                                                            found));
            case Sealed sealed -> Result.success(ofVerdict(ticket, sealed.verdict()));
            case Running _ when ticket.overdue(clock) -> Result.success(ofVerdict(ticket, Verdict.Overdue.overdue()));
            case Running _ -> Result.success(HostSilence.ticketSilence(ticket, fleet, clock).map(cause -> ofVerdict(ticket,
                                                                                                                    Verdict.Running.running(cause.text()))).or(Served::unfinished));
            case Waiting _, Offered _ -> Result.success(Served.unfinished());
        };
    }

    /// The verdict and the cause of a submit the controller refused (design 3.1, `submit` -> `SEALED(REFUSED)`): the refused record the
    /// protocol builds for the reason yields `REFUSED(<reason>)` and its cause through the same two functions as any record.
    static Result<Served> refused(TicketId id, RefusalReason reason, UtcInstant at) {
        return ofRecord(TicketRecord.refused(id, SpecError.Refused.refused(reason), "", at));
    }

    /// #445, #461: the verdict stored at the seal is the one served, whatever the current table says of the record; only a row written before seals were stored is derived.
    private static Result<Served> ofIngested(Ingested ingested, TicketRecord record) {
        return ingested.stored()
                       .map(stored -> Result.success(Served.served(stored.verdict(),
                                                                   CauseTable.cause(record,
                                                                                    stored.verdict()))))
                       .or(() -> ofRecord(record));
    }

    private static Result<Served> ofRecord(TicketRecord record) {
        return VerdictRules.verdict(record).map(verdict -> Served.served(verdict, CauseTable.cause(record, verdict)));
    }

    private static Served ofVerdict(Ticket ticket, Verdict verdict) {
        return Served.served(verdict, CauseTable.cause(unrecorded(ticket), verdict));
    }

    private static TicketRecord unrecorded(Ticket ticket) {
        return TicketRecord.refused(ticket.id(),
                                    SpecError.Refused.refused(RefusalReason.NO_PHASE_OR_GOAL),
                                    "",
                                    ticket.submission().submittedAt());
    }

    record unused() implements Reading {}
}

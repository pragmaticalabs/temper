package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.RecordMissing;
import org.pragmatica.temper.v2.controller.Rederivation.Rederived;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.verdict.StoredSeal;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// VR1 and VR9, on read (C-445-1): the verdict and the cause a ticket is served with are the ones stored when it was sealed, with the rules version; a read never derives them again.
/// `INGESTED` is the stored seal of the row (derived once when its record was stored); `Rederivation` shows what the current rules say of its record apart, only where that differs.
/// A row stored before seals were stored has none, and is served what `Rederivation.ofLegacy` derives, labelled. A controller seal (`REFUSED`, `CANCELLED`, `EXPIRED`, `LOST(agent-unknown | host-retired)`)
/// is the verdict in the row and the cause stored with it; a `RUNNING` ticket whose lease's host is silent is `RUNNING(host-silent: <cause>)` (IB5) with cause `host-silent`; every other
/// live ticket has neither (VR9: a class for every sealed ticket and every live host-silent one).
public sealed interface Reading {
    /// The verdict and the cause served beside a ticket; both are present or both absent. `rederived` is the current rules' reading of the record, present only when it is not the verdict served as stored.
    record Served(Option<Verdict> verdict, Option<TicketCause> cause, Option<Rederived> rederived) {
        public static Served served(Verdict verdict, TicketCause cause) {
            return new Served(Option.some(verdict), Option.some(cause), Option.none());
        }

        public static Served rederived(Verdict verdict, TicketCause cause, Option<Rederived> rederived) {
            return new Served(Option.some(verdict), Option.some(cause), rederived);
        }

        public static Served unfinished() {
            return new Served(Option.none(), Option.none(), Option.none());
        }
    }

    /// `record` is the row's stored record, when the `records` table holds one.
    static Result<Served> served(Ticket ticket, Option<TicketRecord> record, Fleet fleet, ReadClock clock) {
        return switch (ticket.state()) {
            case Ingested ingested -> ingested.seal().fold(() -> record.toResult(RecordMissing.recordMissing(ticket.id()))
                                                                       .flatMap(Rederivation::ofLegacy),
                                                           seal -> Result.success(ofSeal(seal, record)));
            case Sealed sealed -> Result.success(ofSealed(ticket, sealed));
            case Running _ when ticket.overdue(clock) -> Result.success(Served.served(Verdict.Overdue.overdue(),
                                                                                      TicketCause.HOST_SILENT));
            case Running _ -> Result.success(HostSilence.ticketSilence(ticket, fleet, clock).map(cause -> Served.served(Verdict.Running.running(cause.text()),
                                                                                                                        TicketCause.HOST_SILENT)).or(Served::unfinished));
            case Waiting _, Offered _ -> Result.success(Served.unfinished());
        };
    }

    /// The verdict and the cause of a submit the controller refused (design 3.1, `submit` -> `SEALED(REFUSED)`): `REFUSED(<reason>)` with cause `refused`, the whole of rule 1 and row 2 of the tables for a refused record.
    /// MARKED GUESS: a refusal row stores only its reason (the `refusals` table has no seal columns), so the pair is built from it rather than derived; `ReadingCoreTest` pins it equal to the tables' reading of every reason.
    static Result<Served> refused(RefusalReason reason) {
        return Result.success(Served.served(Verdict.Refused.refused(reason), TicketCause.REFUSED));
    }

    private static Served ofSeal(StoredSeal seal, Option<TicketRecord> record) {
        return Served.rederived(seal.verdict().verdict(),
                                seal.cause(),
                                record.flatMap(found -> Rederivation.against(seal.verdict(), found)));
    }

    private static Served ofSealed(Ticket ticket, Sealed sealed) {
        return Served.served(sealed.verdict(),
                             sealed.seal()
                                   .map(StoredSeal::cause)
                                   .or(() -> Rederivation.legacyCause(ticket.id(),
                                                                      ticket.submission().submittedAt(),
                                                                      sealed.verdict())));
    }

    record unused() implements Reading {}
}

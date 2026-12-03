package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The `tickets.state_detail` document: the fields of the variant named by `tickets.state` (MARKED GUESS: the layout, V001
/// names the column and the state names only). One flat record with every field of every variant; a field its variant does not
/// have is absent; an absent `cancel_requested` reads as false (a row written without it, e.g. by the Tickets slice). `verdict` is the wire text of the verdict (`Verdict.verdict` reads it back).
record StateDetail(Option<String> host,
                   Option<Long> epoch,
                   Option<Long> seq,
                   Option<UtcInstant> at,
                   Option<Boolean> cancelRequested,
                   Option<String> refusal,
                   Option<String> verdict,
                   Option<String> hash) {
    private static final Cause UNKNOWN_STATE = Causes.cause("A tickets row names a state the controller does not know");

    private static final Fn1<Cause, String> MISSING = Causes.forOneValue("A tickets row of this state has no %s");

    static StateDetail stateDetail(Option<String> host,
                                   Option<Long> epoch,
                                   Option<Long> seq,
                                   Option<UtcInstant> at,
                                   boolean cancelRequested,
                                   Option<String> refusal,
                                   Option<String> verdict,
                                   Option<String> hash) {
        return new StateDetail(host, epoch, seq, at, Option.some(cancelRequested), refusal, verdict, hash);
    }

    /// The `tickets.state` value of `state`: the bare variant name, not the audit text.
    static String name(TicketState state) {
        return switch (state) {
            case Waiting _ -> "WAITING";
            case Offered _ -> "OFFERED";
            case Running _ -> "RUNNING";
            case Sealed _ -> "SEALED";
            case Ingested _ -> "INGESTED";
        };
    }

    static StateDetail of(TicketState state) {
        return switch (state) {
            case Waiting waiting -> stateDetail(Option.none(),
                                                Option.none(),
                                                Option.none(),
                                                Option.none(),
                                                false,
                                                waiting.refusal(),
                                                Option.none(),
                                                Option.none());
            case Offered offered -> stateDetail(Option.some(offered.host().text()),
                                                Option.some(offered.epoch()),
                                                Option.some(offered.seq()),
                                                Option.some(offered.at()),
                                                false,
                                                Option.none(),
                                                Option.none(),
                                                Option.none());
            case Running running -> stateDetail(Option.some(running.host().text()),
                                                Option.some(running.epoch()),
                                                Option.none(),
                                                Option.none(),
                                                running.cancelRequested(),
                                                Option.none(),
                                                Option.none(),
                                                Option.none());
            case Sealed sealed -> stateDetail(Option.none(),
                                              Option.none(),
                                              Option.none(),
                                              Option.some(sealed.at()),
                                              false,
                                              Option.none(),
                                              Option.some(sealed.verdict().text()),
                                              Option.none());
            case Ingested ingested -> stateDetail(Option.none(),
                                                  Option.none(),
                                                  Option.none(),
                                                  Option.some(ingested.at()),
                                                  false,
                                                  Option.none(),
                                                  Option.none(),
                                                  Option.some(ingested.hash()));
        };
    }

    /// The state the row (`name`, this detail) holds, or the failure of a row that does not hold one.
    Result<TicketState> state(String name) {
        return switch (name) {
            case "WAITING" -> Result.success(refusal.<TicketState> map(Waiting::waitingAfterRefusal).or(Waiting.waiting()));
            case "OFFERED" -> offered();
            case "RUNNING" -> running();
            case "SEALED" -> sealed();
            case "INGESTED" -> ingested();
            default -> UNKNOWN_STATE.result();
        };
    }

    private Result<TicketState> offered() {
        return Result.all(hostName(), required(epoch, "epoch"), required(seq, "seq"), required(at, "at")).<TicketState> map(Offered::offered);
    }

    private Result<TicketState> running() {
        return Result.all(hostName(), required(epoch, "epoch")).<TicketState> map((name, number) -> Running.running(name,
                                                                                                                    number,
                                                                                                                    cancelRequested.or(false)));
    }

    private Result<TicketState> sealed() {
        return Result.all(required(verdict, "verdict").flatMap(Verdict::verdict),
                          required(at, "at"))
                     .<TicketState> map(Sealed::sealed);
    }

    private Result<TicketState> ingested() {
        return Result.all(required(hash, "hash"), required(at, "at")).<TicketState> map(Ingested::ingested);
    }

    private Result<HostName> hostName() {
        return required(host, "host").flatMap(HostName::hostName);
    }

    private static <T> Result<T> required(Option<T> value, String field) {
        return value.toResult(MISSING.apply(field));
    }
}

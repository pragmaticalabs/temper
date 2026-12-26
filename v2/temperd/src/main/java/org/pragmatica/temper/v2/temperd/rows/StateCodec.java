package org.pragmatica.temper.v2.temperd.rows;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.controller.VersionRefusal;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.StoredVerdict;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import com.fasterxml.jackson.annotation.JsonInclude;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// The two `tickets` columns that hold a [TicketState]: `state` is the variant's name (`WAITING`, `OFFERED`, `RUNNING`,
/// `SEALED`, `INGESTED`; the name a list filters on) and `state_detail` is the variant's fields as one JSON object (V001's
/// column; MARKED GUESS: the design names neither). Every writer of a state and every reader of it goes through here, so the
/// row has one form: a sibling slice that writes a ticket state calls [#encode]. An absent `slot` reads as false. An absent `cancel_requested` reads as false
/// (a `RUNNING` row written without it, e.g. by a fixture or an older writer, is not corrupt).
public sealed interface StateCodec {
    String WAITING = "WAITING";
    String OFFERED = "OFFERED";
    String RUNNING = "RUNNING";
    String SEALED = "SEALED";
    String INGESTED = "INGESTED";
    Fn1<Cause, String> LACKS = Causes.forOneValue("State detail lacks %s");
    Fn1<Cause, String> UNKNOWN_STATE = Causes.forOneValue("Unknown ticket state %s");

    /// The two column values of one state.
    record Columns(String state, String detail) {
        public static Columns columns(String state, String detail) {
            return new Columns(state, detail);
        }
    }

    /// One `VersionRefusal` as stored (#352): the refusing host, the agent version it refused at and the reason's spelling.
    record Held(String host, String version, String reason) {
        public static Held held(String host, String version, String reason) {
            return new Held(host, version, reason);
        }

        static Held of(VersionRefusal refusal) {
            return held(refusal.host().text(),
                        refusal.version(),
                        refusal.reason().text());
        }

        Result<VersionRefusal> parsed() {
            return Result.all(HostName.hostName(host),
                              RefusalReason.refusalReason(reason))
                         .map((name, why) -> VersionRefusal.versionRefusal(name, version, why));
        }
    }

    /// The fields of every variant in one object; a field the variant has not is absent.
    record Detail(Option<String> refusal,
                  Option<String> host,
                  Option<Long> epoch,
                  Option<Long> seq,
                  Option<String> at,
                  Option<Boolean> cancelRequested,
                  Option<String> verdict,
                  Option<String> hash,
                  Option<List<Held>> refusals,
                  Option<Integer> rulesVersion,
                  @JsonInclude(JsonInclude.Include.NON_EMPTY) Option<Boolean> slot) {
        public static Detail detail(Option<String> refusal,
                                    Option<String> host,
                                    Option<Long> epoch,
                                    Option<Long> seq,
                                    Option<String> at,
                                    Option<Boolean> cancelRequested,
                                    Option<String> verdict,
                                    Option<String> hash,
                                    Option<List<Held>> refusals) {
            return new Detail(refusal, host, epoch, seq, at, cancelRequested, verdict, hash, refusals, none(), none());
        }

        /// The detail of an `INGESTED` row: the verdict stored at its seal and the rules version it was derived under (#445), both absent for a row written before them.
        static Detail ofIngested(Ingested ingested) {
            return new Detail(none(),
                              none(),
                              none(),
                              none(),
                              some(ingested.at().text()),
                              none(),
                              ingested.stored().map(stored -> stored.verdict()
                                                                    .text()),
                              some(ingested.hash()),
                              none(),
                              ingested.stored().map(StoredVerdict::verdictRulesVersion),
                              none());
        }

        static Detail ofWaiting(Waiting waiting, List<VersionRefusal> refusals) {
            return detail(waiting.refusal(),
                          none(),
                          none(),
                          none(),
                          waiting.since().map(UtcInstant::text),
                          none(),
                          none(),
                          none(),
                          held(refusals));
        }

        static Detail ofOffered(Offered offered, List<VersionRefusal> refusals) {
            return detail(none(),
                          some(offered.host().text()),
                          some(offered.epoch()),
                          some(offered.seq()),
                          some(offered.at().text()),
                          none(),
                          none(),
                          none(),
                          held(refusals)).marked(offered.slot());
        }

        static Detail ofRunning(Running running) {
            return detail(none(),
                          some(running.host().text()),
                          some(running.epoch()),
                          none(),
                          running.since().map(UtcInstant::text),
                          some(running.cancelRequested()),
                          none(),
                          none(),
                          none()).marked(running.slot());
        }

        static Detail ofSealed(Sealed sealed) {
            return detail(none(),
                          none(),
                          none(),
                          none(),
                          some(sealed.at().text()),
                          none(),
                          some(sealed.verdict().text()),
                          none(),
                          none());
        }

        /// The slot mark is written only when set, so a row of a job outside the slot is the row older releases wrote.
        private Detail marked(boolean inSlot) {
            return new Detail(refusal,
                              host,
                              epoch,
                              seq,
                              at,
                              cancelRequested,
                              verdict,
                              hash,
                              refusals,
                              rulesVersion,
                              inSlot
                              ? some(true)
                              : none());
        }

        /// The refusals as stored: absent when there are none, so a row without any is the row older releases wrote.
        private static Option<List<Held>> held(List<VersionRefusal> refusals) {
            return refusals.isEmpty()
                   ? none()
                   : some(refusals.stream().map(Held::of).toList());
        }
    }

    /// The variant's name, the value of the `state` column.
    static String name(TicketState state) {
        return switch (state) {
            case Waiting _ -> WAITING;
            case Offered _ -> OFFERED;
            case Running _ -> RUNNING;
            case Sealed _ -> SEALED;
            case Ingested _ -> INGESTED;
        };
    }

    static boolean isName(String text) {
        return switch (text) {
            case WAITING, OFFERED, RUNNING, SEALED, INGESTED -> true;
            default -> false;
        };
    }

    static Result<Columns> encode(TicketState state) {
        return encode(state, List.of());
    }

    /// The columns of `state` with the ticket's version-bound refusals, which only a `WAITING` or `OFFERED` row keeps (#352).
    static Result<Columns> encode(TicketState state, List<VersionRefusal> refusals) {
        return ProtocolJson.mapper()
                           .writeAsString(detailOf(state, refusals))
                           .map(json -> Columns.columns(name(state),
                                                        json));
    }

    static Result<TicketState> decode(String state, String detail) {
        return ProtocolJson.mapper()
                           .readString(detail, Detail.class)
                           .flatMap(fields -> decoded(state, fields));
    }

    /// The version-bound refusals a stored row holds; none for a row written before they were kept, or one that is not queued.
    static Result<List<VersionRefusal>> refusals(String detail) {
        return ProtocolJson.mapper()
                           .readString(detail, Detail.class)
                           .flatMap(fields -> Result.allOf(fields.refusals()
                                                                 .or(List.of())
                                                                 .stream()
                                                                 .map(Held::parsed)
                                                                 .toList()));
    }

    private static Detail detailOf(TicketState state, List<VersionRefusal> refusals) {
        return switch (state) {
            case Waiting waiting -> Detail.ofWaiting(waiting, refusals);
            case Offered offered -> Detail.ofOffered(offered, refusals);
            case Running running -> Detail.ofRunning(running);
            case Sealed sealed -> Detail.ofSealed(sealed);
            case Ingested ingested -> Detail.ofIngested(ingested);
        };
    }

    private static Result<TicketState> decoded(String state, Detail fields) {
        return switch (state) {
            case WAITING -> waiting(fields);
            case OFFERED -> offered(fields);
            case RUNNING -> running(fields);
            case SEALED -> sealed(fields);
            case INGESTED -> ingested(fields);
            default -> UNKNOWN_STATE.apply(state).result();
        };
    }

    /// `at` of a waiting row is its `eligible_since` (a requeue); absent, the ticket's eligibility starts at its submit time.
    private static Result<TicketState> waiting(Detail fields) {
        Result<Option<UtcInstant>> since = fields.at()
                                                 .map(text -> UtcInstant.utcInstant(text).map(Option::some))
                                                 .or(() -> success(Option.none()));

        return since.map(eligible -> Waiting.waiting(fields.refusal(), eligible));
    }

    private static Result<TicketState> offered(Detail fields) {
        return Result.all(host(fields),
                          required(fields.epoch(),
                                   "epoch"),
                          required(fields.seq(),
                                   "seq"),
                          instant(fields))
                     .map((name, number, sequence, offeredAt) -> Offered.offered(name,
                                                                                 number,
                                                                                 sequence,
                                                                                 offeredAt,
                                                                                 fields.slot().or(false)));
    }

    /// `at` of a running row is its accept time (`since`); a row stored before the field existed has none.
    private static Result<TicketState> running(Detail fields) {
        Result<Option<UtcInstant>> since = fields.at()
                                                 .map(text -> UtcInstant.utcInstant(text).map(Option::some))
                                                 .or(() -> success(Option.none()));

        return Result.all(host(fields),
                          required(fields.epoch(),
                                   "epoch"),
                          since)
                     .map((name, number, accepted) -> Running.running(name,
                                                                      number,
                                                                      fields.cancelRequested().or(false),
                                                                      accepted,
                                                                      fields.slot().or(false)));
    }

    private static Result<TicketState> sealed(Detail fields) {
        return Result.all(required(fields.verdict(),
                                   "verdict").flatMap(Verdict::verdict),
                          instant(fields))
                     .map(Sealed::sealed);
    }

    private static Result<TicketState> ingested(Detail fields) {
        return Result.all(required(fields.hash(),
                                   "hash"),
                          instant(fields),
                          storedVerdict(fields))
                     .map(Ingested::ingested);
    }

    /// The seal stored with an ingest (#445): both fields or neither; a verdict without its rules version, or the reverse, is a corrupt row, never a guessed one.
    private static Result<Option<StoredVerdict>> storedVerdict(Detail fields) {
        return fields.verdict()
                     .flatMap(text -> fields.rulesVersion()
                                            .map(version -> sealedAs(text, version)))
                     .or(() -> storedAbsent(fields));
    }

    private static Result<Option<StoredVerdict>> sealedAs(String text, int version) {
        return Verdict.verdict(text).map(verdict -> Option.some(StoredVerdict.storedVerdict(verdict, version)));
    }

    private static Result<Option<StoredVerdict>> storedAbsent(Detail fields) {
        return fields.verdict()
                     .isPresent() || fields.rulesVersion()
                                           .isPresent()
               ? LACKS.apply(fields.verdict().isPresent()
                             ? "rules_version"
                             : "verdict").result()
               : success(Option.none());
    }

    private static Result<HostName> host(Detail fields) {
        return required(fields.host(), "host").flatMap(HostName::hostName);
    }

    private static Result<UtcInstant> instant(Detail fields) {
        return required(fields.at(), "at").flatMap(UtcInstant::utcInstant);
    }

    private static <T> Result<T> required(Option<T> value, String field) {
        return value.toResult(LACKS.apply(field));
    }

    record unused() implements StateCodec {}
}

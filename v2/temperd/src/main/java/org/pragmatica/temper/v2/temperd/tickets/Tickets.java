package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.Admission;
import org.pragmatica.temper.v2.controller.Dedup;
import org.pragmatica.temper.v2.controller.Dedup.Candidate;
import org.pragmatica.temper.v2.controller.Dedup.DedupOf;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostSilence;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Reading;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketListing;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.UsualRun;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.temperd.rows.Blobs;
import org.pragmatica.temper.v2.temperd.rows.RowRead.Decoded;
import org.pragmatica.temper.v2.temperd.rows.RowRead.Unreadable;
import org.pragmatica.temper.v2.temperd.rows.RowRead;
import org.pragmatica.temper.v2.temperd.rows.TicketRows.Stored;
import org.pragmatica.temper.v2.temperd.rows.UnreadableRow;
import org.pragmatica.temper.v2.temperd.rows.UnreadableRows;
import org.pragmatica.temper.v2.temperd.tickets.PastRuns.Booking;
import org.pragmatica.temper.v2.temperd.rows.RunTimes;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.BadRequest;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.NoSuchSource;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.NoSuchTicket;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.UnreadableTicket;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.Parsing;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// The Tickets slice (design 11.1): `submit` (VR8 dedup, F14 guard and the one `WAITING` insert in one transaction), then the read side: one ticket with its record, verdict and cause (VR1, VR9: computed by the core's
/// [Reading] on every read, never stored), the list with `lane`, `host`, `state` and `since` (sealed and ingested tickets
/// included: [TicketListing]), and `cancel` (the core's [Ticket#cancelledBy], acting on `OFFERED` without the agent). Every rule
/// lives in the core; this slice reads rows, calls the core and writes the one state row in one transaction.
/// The lazy rows (an offer older than `K`, a queue deadline past) are applied in memory on every read and by `cancel` before it
/// acts; this slice never writes them (MARKED GUESS: the poll that owns the offers persists them).
/// Served routes: [TicketsRoutes], which are hand-written because a generated route cannot take a raw JSON body beside a path
/// parameter.
@Slice
public interface Tickets {
    /// The question of [#ticket]: which ticket.
    record TicketQuery(TicketId id) {
        public static TicketQuery ticketQuery(TicketId id) {
            return new TicketQuery(id);
        }
    }

    /// The question of [#log] and of [#reports]: which ticket.
    record LogQuery(TicketId id) {
        public static LogQuery logQuery(TicketId id) {
            return new LogQuery(id);
        }
    }

    /// The answer of [#reports]: the `reports.xml` member of the ticket's archive, as text; it is cut at its end when the archive's bound cut it.
    record ReportsServed(String reports) {
        public static ReportsServed reportsServed(String reports) {
            return new ReportsServed(reports);
        }
    }

    /// The answer of [#log]: the `log` member of the ticket's archive, as text.
    record LogServed(String log) {
        public static LogServed logServed(String log) {
            return new LogServed(log);
        }
    }

    /// The command of [#cancel]: which ticket, and the lane the request names (C-S3-CANCEL: the lane compare binds every non-admin cancel; the admin cancel is [Admin]).
    record CancelCommand(TicketId id, String lane) {
        public static CancelCommand cancelCommand(TicketId id, String lane) {
            return new CancelCommand(id, lane);
        }
    }

    /// The command of [#submit]: the lane, the spec as the CLI wrote it (parsed by `Spec.parse`, the only reader), the sha256 of the
    /// source bundle the blob store holds and an optional pin to one host. The agent version VR8's key carries is not the submitter's to
    /// say: the controller stamps the fleet's (`FLEET_AGENT_VERSION`). `parent` is the lane that asked for the job when `lane` is not it
    /// (temper#553: `prove` books under a lane of its own): it gives the priority, sees the ticket in its list and may cancel it. It is
    /// no part of the spec nor of the dedup key, and a dedup answer changes nothing on the row it names.
    record SubmitCommand(String lane, RawSpec spec, String source, Option<String> pin, Option<String> parent) {
        /// MARKED GUESS: the version of the agent that produced the records, one version fleet-wide under the big bang (C-V226-GUESSES);
        /// it is the agent's own `HostPollSource.AGENT_VERSION`, which `SubmitStampsFleetAgentVersionHttpTest` pins. A poll reports the
        /// agent's version too, but nothing stores it yet; the day fleets mix versions the stamp reads the host row instead.
        static final String FLEET_AGENT_VERSION = "v2-s2wp9";
        /// A spec above `0.75 * MemTotal` is `Spec.parse`'s refusal, but no row of `hosts` carries `MemTotal` (MARKED GUESS: the
        /// F14 guard, `b <= H_nominal`, bounds `b` by `Q`, which is below `MemTotal`, so the bound is the guard's and this is
        /// one pebibyte, a value no host reaches).
        private static final long UNKNOWN_MEM_TOTAL = 1L<< 50;
        /// MARKED GUESS: the queue deadline (AD8) is a day after the submit; S0 measures the real number (design 4.3).
        private static final Duration QUEUE_DEADLINE = Duration.ofDays(1);

        public static SubmitCommand submitCommand(String lane,
                                                  RawSpec spec,
                                                  String source,
                                                  Option<String> pin,
                                                  Option<String> parent) {
            return new SubmitCommand(lane, spec, source, pin, parent);
        }

        /// The request body, read as the protocol's JSON; anything else is a `400` naming the body.
        public static Result<SubmitCommand> parse(String body) {
            return ProtocolJson.mapper()
                               .readString(body, SubmitCommand.class)
                               .mapError(cause -> BadRequest.badRequest("body",
                                                                        cause.message()))
                               .flatMap(SubmitCommand::named);
        }

        /// An empty `lane` or `parent` names no lane: a `400` naming the part, as for the list's `lane`.
        private Result<SubmitCommand> named() {
            return Result.all(Verify.ensure(Option.option(lane).or(""),
                                            Verify.Is::present,
                                            BadRequest.badRequest("lane", "empty")),
                              Verify.ensureOption(parent,
                                                  Verify.Is::present,
                                                  BadRequest.badRequest("parent", "empty")))
                         .map((_, _) -> this);
        }

        /// The ticket this command makes at `clock.now()`, in `lane`'s `priority`: a new id, the spec parsed, the budget `b`
        /// from `--mem`, the repository spelled as `fleet`'s mirrors spell it (#565), VR8's key over that spelling (none for `--fresh`, `--repeat`, `mutate`, `exec`).
        Result<Submission> submission(int priority, ReadClock clock, Fleet fleet) {
            return Result.all(Spec.parse(spec, UNKNOWN_MEM_TOTAL).map(fleet::spelled),
                              Parsing.optionally(pin, this::pinName),
                              UtcInstant.utcInstant(clock.now().value().plus(QUEUE_DEADLINE)))
                         .map((parsed, pinned, deadline) -> Submission.submission(TicketId.fresh(),
                                                                                  parsed,
                                                                                  priority,
                                                                                  clock.now(),
                                                                                  deadline,
                                                                                  parsed.asked(),
                                                                                  pinned,
                                                                                  source,
                                                                                  parsed.dedupKey(FLEET_AGENT_VERSION,
                                                                                                  pinned.map(HostName::text))));
        }

        /// The spec as parsed, none for one the submit refuses.
        Option<Spec> parsedSpec() {
            return Spec.parse(spec, UNKNOWN_MEM_TOTAL).option();
        }

        private Result<HostName> pinName(String raw) {
            return HostName.hostName(raw).mapError(cause -> BadRequest.badRequest("pin", cause.message()));
        }
    }

    /// What a submit reads from the runs behind it, before its transaction: the learned booking (#576), the run times
    /// (temper#624) and the run-time hint (temper#625).
    record Past(Booking learned, RunTimes.History times, Option<UsualRun> usual) {
        static Past past(Booking learned, RunTimes.History times, Option<UsualRun> usual) {
            return new Past(learned, times, usual);
        }
    }

    /// The answer of [#submit]: the id of the ticket, and whether it is the id of an existing one (`dedup`: VR8's `dedup-of <id>`,
    /// never a new id). `text` is the line a CLI prints: `dedup-of <id>` loud, or `ticket <id>` for a new ticket.
    /// `usualRun` (temper#625) is set only for a new ticket whose deadline is close to the usual run time of its shape.
    record SubmitAnswer(String id, boolean dedup, String text, Option<UsualRun> usualRun) {
        public static SubmitAnswer created(TicketId id, Option<UsualRun> usualRun) {
            return new SubmitAnswer(id.text(), false, "ticket " + id.text(), usualRun);
        }

        public static SubmitAnswer dedupOf(DedupOf hit) {
            return new SubmitAnswer(hit.of().text(),
                                    true,
                                    hit.text(),
                                    Option.none());
        }
    }

    /// The question of [#list], every part parsed: `lane` is the lane the ticket was submitted to or its parent lane, `host` the host a live
    /// ticket is offered to or runs on (MARKED GUESS: a sealed or ingested ticket has no host here), `state` one of
    /// `WAITING`, `OFFERED`, `RUNNING`, `SEALED`, `INGESTED`, `since` the submit time a ticket is at or after.
    record ListQuery(Option<String> lane, Option<HostName> host, Option<String> state, Option<UtcInstant> since) {
        public static ListQuery listQuery(Option<String> lane,
                                          Option<HostName> host,
                                          Option<String> state,
                                          Option<UtcInstant> since) {
            return new ListQuery(lane, host, state, since);
        }

        /// What the SQL may filter on without decoding a row (#556): lane, `since` and the stored states a ticket shown in the wanted state can
        /// have. A lapsed offer or a passed queue deadline is applied in memory, so the exact state filter stays after the decode.
        ListSql sql() {
            var clauses = Stream.of(lane.map(wanted -> ListSql.listSql("(t.lane = ? OR t.parent = ?)",
                                                                       wanted,
                                                                       wanted)),
                                    since.map(wanted -> ListSql.listSql("t.submitted_at >= ?",
                                                                        wanted.value().truncatedTo(ChronoUnit.MICROS))),
                                    state.map(wanted -> ListSql.listSql("t.state IN (" + storedStates(wanted) + ")")))
                                .flatMap(Option::stream)
                                .toList();

            return ListSql.joined(clauses);
        }

        /// `wanted` is one of the state names [#parse] accepts, so it is safe in the text.
        private static String storedStates(String wanted) {
            return switch (wanted) {
                case "WAITING" -> "'WAITING', 'OFFERED'";
                case "SEALED" -> "'SEALED', 'WAITING', 'OFFERED', 'RUNNING'";
                default -> "'" + wanted + "'";
            };
        }

        /// The raw query parts of the route, each refused as a `400` naming the part.
        public static Result<ListQuery> parse(Option<String> lane,
                                              Option<String> host,
                                              Option<String> state,
                                              Option<String> since) {
            return Result.all(Parsing.optionally(lane, ListQuery::laneName),
                              Parsing.optionally(host, ListQuery::hostName),
                              Parsing.optionally(state, ListQuery::stateName),
                              Parsing.optionally(since, ListQuery::sinceTime))
                         .map(ListQuery::listQuery);
        }

        /// The state and host filters, on a ticket whose lazy rows are applied.
        boolean matches(Ticket ticket) {
            return state.map(wanted -> wanted.equals(StateCodec.name(ticket.state())))
                        .or(true) && host.map(wanted -> leasedTo(ticket, wanted))
                                         .or(true);
        }

        private static boolean leasedTo(Ticket ticket, HostName host) {
            return switch (ticket.state()) {
                case Offered offered -> offered.host().equals(host);
                case Running running -> running.host().equals(host);
                default -> false;
            };
        }

        private static Result<String> laneName(String raw) {
            return Verify.ensure(raw, Verify.Is::present, BadRequest.badRequest("lane", "empty"));
        }

        private static Result<HostName> hostName(String raw) {
            return HostName.hostName(raw).mapError(cause -> BadRequest.badRequest("host", cause.message()));
        }

        private static Result<String> stateName(String raw) {
            return Verify.ensure(raw, StateCodec::isName, BadRequest.badRequest("state", "not a state name: " + raw));
        }

        private static Result<UtcInstant> sinceTime(String raw) {
            return UtcInstant.utcInstant(raw).mapError(cause -> BadRequest.badRequest("since", cause.message()));
        }
    }

    /// A `WHERE` clause (or the whole `WHERE` of a list query) with its parameters.
    record ListSql(String text, List<Object> parameters) {
        static ListSql listSql(String text, Object... parameters) {
            return new ListSql(text, List.of(parameters));
        }

        static ListSql joined(List<ListSql> clauses) {
            var text = clauses.stream().map(ListSql::text).collect(Collectors.joining(" AND "));

            return new ListSql(clauses.isEmpty()
                               ? ""
                               : " WHERE " + text,
                               clauses.stream().flatMap(clause -> clause.parameters()
                                                                        .stream()).toList());
        }
    }

    /// A ticket as served: the row, its spec (immutable since submit, VR1; absent for a refusal, which never became a `Spec`), the record when one is stored, and the verdict and
    /// cause the core computes beside them (both present or both absent). `state` is the displayed state: a `RUNNING` ticket on
    /// a silent host reads `RUNNING(host-silent: <cause>)` (IB5). `asked` is there only when the booking (`budget`) is not what was asked (#576).
    /// `failedBefore` are the tests that failed in the run a re-book replaces, on the ticket's own answer only: a list row leaves it empty.
    /// `failedBeforeTotal` is how many failed: the record keeps the names of the first 50.
    record TicketServed(String id,
                        String state,
                        String lane,
                        Option<String> parent,
                        long lastSeq,
                        int priority,
                        UtcInstant submittedAt,
                        UtcInstant deadline,
                        long budget,
                        Option<Long> asked,
                        Option<String> pin,
                        String source,
                        Option<Spec> spec,
                        Option<TicketRecord> record,
                        Option<Verdict> verdict,
                        Option<TicketCause> cause,
                        Option<String> original,
                        Option<String> rebookedAs,
                        List<String> failedBefore,
                        int failedBeforeTotal) {
        private static final UtcInstant EPOCH = UtcInstant.fromWire("1970-01-01T00:00:00Z");

        public static TicketServed ticketServed(String id,
                                                String state,
                                                String lane,
                                                Option<String> parent,
                                                long lastSeq,
                                                int priority,
                                                UtcInstant submittedAt,
                                                UtcInstant deadline,
                                                long budget,
                                                Option<Long> asked,
                                                Option<String> pin,
                                                String source,
                                                Option<Spec> spec,
                                                Option<TicketRecord> record,
                                                Option<Verdict> verdict,
                                                Option<TicketCause> cause,
                                                Option<String> original,
                                                Option<String> rebookedAs,
                                                List<String> failedBefore,
                                                int failedBeforeTotal) {
            return new TicketServed(id,
                                    state,
                                    lane,
                                    parent,
                                    lastSeq,
                                    priority,
                                    submittedAt,
                                    deadline,
                                    budget,
                                    asked,
                                    pin,
                                    source,
                                    spec,
                                    record,
                                    verdict,
                                    cause,
                                    original,
                                    rebookedAs,
                                    List.copyOf(failedBefore),
                                    failedBeforeTotal);
        }

        /// #538, C-T538: this re-book answers for `original`, the ticket the caller asked about: the one seal the lane sees, with both ids attached. `rebookedAs` is
        /// the re-book's id, the one this answer carries.
        TicketServed answeringFor(String originalId) {
            return ticketServed(id,
                                state,
                                lane,
                                parent,
                                lastSeq,
                                priority,
                                submittedAt,
                                deadline,
                                budget,
                                asked,
                                pin,
                                source,
                                spec,
                                record,
                                verdict,
                                cause,
                                Option.some(originalId),
                                Option.some(id),
                                failedBefore,
                                failedBeforeTotal);
        }

        /// This re-book with the names of the tests that failed in the run it replaces, so the lane sees them although that run counts for nothing.
        TicketServed withFailedBefore(Summary replaced) {
            return ticketServed(id,
                                state,
                                lane,
                                parent,
                                lastSeq,
                                priority,
                                submittedAt,
                                deadline,
                                budget,
                                asked,
                                pin,
                                source,
                                spec,
                                record,
                                verdict,
                                cause,
                                original,
                                rebookedAs,
                                replaced.failures(),
                                replaced.failuresTotal());
        }

        /// A row this release cannot decode (#556): its plain columns, state `UNREADABLE`, and no spec, record, verdict or cause, so it
        /// never looks finished.
        static TicketServed unreadable(UnreadableRow row) {
            return unreadable(row.id(),
                              row.lane(),
                              row.parent(),
                              row.lastSeq(),
                              row.priority(),
                              row.submittedAt(),
                              row.deadline(),
                              row.budget(),
                              row.pin(),
                              row.source());
        }

        static TicketServed unreadable(String id,
                                       String lane,
                                       Option<String> parent,
                                       long lastSeq,
                                       int priority,
                                       UtcInstant submittedAt,
                                       UtcInstant deadline,
                                       long budget,
                                       Option<String> pin,
                                       String source) {
            return ticketServed(id,
                                "UNREADABLE",
                                lane,
                                parent,
                                lastSeq,
                                priority,
                                submittedAt,
                                deadline,
                                budget,
                                Option.none(),
                                pin,
                                source,
                                Option.none(),
                                Option.none(),
                                Option.none(),
                                Option.none(),
                                Option.none(),
                                Option.none(),
                                List.of(),
                                0);
        }

        /// A refusal as a sealed ticket: `SEALED`, the verdict and cause the core computes for a refused record, no spec. MARKED GUESS:
        /// the columns a refusal has no value for read as zero (`lastSeq`, `priority`, `budget`) and the deadline as the submit time
        /// (it is born sealed, nothing waits).
        static Result<TicketServed> refused(Refusals.RefusedRow row) {
            return Reading.refused(row.id(),
                                   row.reason(),
                                   row.at())
                          .map(beside -> ticketServed(row.id().text(),
                                                      "SEALED",
                                                      row.lane(),
                                                      row.parent(),
                                                      0,
                                                      0,
                                                      row.at(),
                                                      row.at(),
                                                      0,
                                                      Option.none(),
                                                      Option.none(),
                                                      row.source(),
                                                      Option.none(),
                                                      Option.none(),
                                                      beside.verdict(),
                                                      beside.cause(),
                                                      Option.none(),
                                                      Option.none(),
                                                      List.of(),
                                                      0));
        }

        static Result<TicketServed> served(Stored stored, Fleet fleet, ReadClock clock) {
            var ticket = stored.ticket().viewed(clock);

            return Reading.served(ticket,
                                  stored.record(),
                                  fleet,
                                  clock)
                          .onSuccess(_ -> UnreadableRows.served(ticket.id().text()))
                          .map(beside -> assembled(stored,
                                                   ticket,
                                                   beside,
                                                   HostSilence.displayState(ticket, fleet, clock)));
        }

        static List<TicketServed> listed(List<Stored> rows, ListQuery query, Fleet fleet, ReadClock clock) {
            var byId = rows.stream()
                           .map(row -> row.withTicket(row.ticket().viewed(clock)))
                           .collect(Collectors.toMap(row -> row.ticket()
                                                               .id(),
                                                     row -> row));
            var matching = TicketListing.since(byId.values()
                                                   .stream()
                                                   .map(Stored::ticket)
                                                   .filter(query::matches)
                                                   .toList(),
                                               query.since().or(EPOCH));

            return matching.stream()
                           .map(ticket -> listedRow(byId.get(ticket.id()),
                                                    fleet,
                                                    clock))
                           .toList();
        }

        /// FER (#556): a row that cannot be served is listed `UNREADABLE`, so it shows no verdict and the others are listed; its id
        /// raises `ticket-unreadable` through [UnreadableRows#unserved].
        private static TicketServed listedRow(Stored stored, Fleet fleet, ReadClock clock) {
            var id = stored.ticket().id().text();

            return served(stored, fleet, clock).onFailure(cause -> UnreadableRows.unserved(id, cause))
                         .or(() -> unserved(stored));
        }

        private static TicketServed unserved(Stored stored) {
            var submission = stored.ticket().submission();

            return unreadable(stored.ticket().id().text(),
                              stored.lane(),
                              stored.parent(),
                              stored.ticket().lastSeq(),
                              submission.priority(),
                              submission.submittedAt(),
                              submission.deadline(),
                              submission.budget(),
                              submission.pin().map(HostName::text),
                              submission.source());
        }

        private static TicketServed assembled(Stored stored, Ticket ticket, Reading.Served beside, String displayed) {
            var submission = ticket.submission();

            return ticketServed(ticket.id().text(),
                                displayed,
                                stored.lane(),
                                stored.parent(),
                                ticket.lastSeq(),
                                submission.priority(),
                                submission.submittedAt(),
                                submission.deadline(),
                                submission.budget(),
                                Option.some(submission.asked()).filter(asked -> asked != submission.budget()),
                                submission.pin().map(HostName::text),
                                submission.source(),
                                Option.some(submission.spec()),
                                stored.record(),
                                beside.verdict(),
                                beside.cause(),
                                submission.rebook().map(link -> link.of()
                                                                    .text()),
                                Option.none(),
                                List.of(),
                                0);
        }
    }

    Promise<Option<TicketServed>> ticket(TicketQuery query);
    Promise<List<TicketServed>> list(ListQuery query);
    Promise<TicketServed> cancel(CancelCommand command);
    Promise<LogServed> log(LogQuery query);
    Promise<ReportsServed> reports(LogQuery query);
    Promise<SubmitAnswer> submit(SubmitCommand command);

    static Tickets tickets(@Sql SqlConnector connector) {
        return new tickets(connector);
    }

    /// Every derived state is read against `ControllerClock` (IB5: the process start and the time of the read).
    record tickets(SqlConnector connector) implements Tickets {
        private static final String BY_ID = TicketRows.SELECT + " WHERE t.id = ?";
        private static final String LOCKED_BY_ID = BY_ID + " FOR UPDATE OF t";
        private static final String BY_DEDUP_KEY = TicketRows.SELECT + " WHERE t.dedup_key = ?";
        /// #538: the re-book replacing a ticket, when it has one; a ticket and its re-book answer as one result (the re-book's seal, the original id attached).
        private static final String REBOOKED_AS = "SELECT rebooked_as FROM tickets WHERE id = ? AND rebooked_as IS NOT NULL";
        private static final String REBOOKED = "SELECT id FROM tickets WHERE rebooked_as IS NOT NULL";
        private static final String LANE_PRIORITY = "SELECT priority FROM lane_prio WHERE lane = ?";
        /// MARKED GUESS: a lane with no `lane_prio` row is class 0 (the design fixes no default class).
        private static final int DEFAULT_PRIORITY = 0;

        @Override
        public Promise<Option<TicketServed>> ticket(TicketQuery query) {
            return connector.queryOptional(BY_ID,
                                           RowRead.readingWithChain(TicketRows::stored),
                                           query.id().text())
                            .flatMap(found -> found.fold(() -> Refusals.served(connector,
                                                                               query.id()),
                                                         read -> shown(read).map(Option::some)));
        }

        private Promise<TicketServed> shown(RowRead<Stored> read) {
            return switch (read) {
                case Decoded<Stored>(var stored) -> following(stored.ticket().id().text(),
                                                              () -> serve(connector, stored));
                case Unreadable<Stored>(var row) -> following(row.id(),
                                                              () -> Promise.success(TicketServed.unreadable(row)));
            };
        }

        /// The answer of the re-book of `originalId` when there is one (#538), else `own`; an unreadable original has one just as well (#556).
        private Promise<TicketServed> following(String originalId, Supplier<Promise<TicketServed>> own) {
            return connector.queryOptional(REBOOKED_AS,
                                           row -> row.getString("rebooked_as"),
                                           originalId)
                            .flatMap(rebook -> rebook.fold(own,
                                                           id -> replacement(originalId, id, own)));
        }

        private Promise<TicketServed> replacement(String originalId,
                                                  String rebookId,
                                                  Supplier<Promise<TicketServed>> own) {
            return connector.queryOptional(BY_ID,
                                           RowRead.readingWithChain(TicketRows::stored),
                                           rebookId)
                            .flatMap(found -> found.fold(own,
                                                         rebook -> answering(originalId, rebook)));
        }

        private Promise<TicketServed> answering(String originalId, RowRead<Stored> rebook) {
            return switch (rebook) {
                case Decoded<Stored>(var stored) -> serve(connector, stored).map(served -> served.answeringFor(originalId));
                case Unreadable<Stored>(var row) -> Promise.success(TicketServed.unreadable(row).answeringFor(originalId));
            };
        }

        private Promise<List<TicketServed>> withoutReplaced(List<TicketServed> tickets) {
            return connector.queryList(REBOOKED,
                                       row -> row.getString("id"))
                            .map(replaced -> tickets.stream()
                                                    .filter(served -> !replaced.contains(served.id()))
                                                    .toList());
        }

        @Override
        public Promise<List<TicketServed>> list(ListQuery query) {
            return rows(query).flatMap(rows -> decoded(query, rows).map(served -> withUnreadable(served, rows)))
                       .flatMap(tickets -> Refusals.listed(connector, query, tickets));
        }

        private Promise<List<TicketServed>> decoded(ListQuery query, List<RowRead<Stored>> rows) {
            var stored = rows.stream().flatMap(RowRead::decodedOnly).toList();

            return clockAndFleet(connector).flatMap((clock, fleet) -> Promise.success(TicketServed.listed(stored,
                                                                                                          query,
                                                                                                          fleet,
                                                                                                          clock)))
                                .flatMap(this::withoutReplaced);
        }

        /// Every unreadable row the SQL filter passed is listed (#556), with no host filter: its columns name none.
        private static List<TicketServed> withUnreadable(List<TicketServed> served, List<RowRead<Stored>> rows) {
            return Stream.concat(served.stream(),
                                 rows.stream().flatMap(RowRead::unreadableOnly).map(TicketServed::unreadable))
                         .toList();
        }

        @Override
        public Promise<LogServed> log(LogQuery query) {
            return TicketLog.read(connector, query.id());
        }

        @Override
        public Promise<ReportsServed> reports(LogQuery query) {
            return TicketLog.reports(connector, query.id());
        }

        @Override
        public Promise<TicketServed> cancel(CancelCommand command) {
            return connector.transactional(transaction -> transaction.queryOptional(LOCKED_BY_ID,
                                                                                    RowRead.readingWithChain(TicketRows::stored),
                                                                                    command.id().text())
                                                                     .flatMap(found -> found.async(NoSuchTicket.noSuchTicket(command.id())))
                                                                     .flatMap(read -> read.decodedOr(UnreadableTicket::unreadableTicket)
                                                                                          .async())
                                                                     .flatMap(stored -> cancelled(transaction,
                                                                                                  stored,
                                                                                                  command.lane())));
        }

        /// VR8, F14 and the insert in one transaction: the source is held (and its `last_ref_at` refreshed), the spec parses, a dedup
        /// target answers `dedup-of`, else the core's guard admits the budget against the fleet and the one `WAITING` row is written.
        /// MARKED GUESS: a dedup hit is answered before the fleet guard (a `PASSED` record needs no host). A refusal the design seals
        /// (design 3.1, `SEALED(REFUSED)`) rolls the submit back and is then written, by its own transaction, as the ticket it seals:
        /// see [Refusals].
        @Override
        public Promise<SubmitAnswer> submit(SubmitCommand command) {
            return past(command.parsedSpec()).flatMap(past -> written(command, past))
                       .fold(result -> result.fold(cause -> Refusals.refusal(connector, command, cause),
                                                   Promise::<SubmitAnswer> success));
        }

        private Promise<Past> past(Option<Spec> spec) {
            return Promise.all(PastRuns.learned(connector, spec),
                               RunTimes.history(connector, spec),
                               RunTimes.usual(connector, spec))
                          .map(Past::past);
        }

        /// The submit's transaction. `past` is read before it (#576, temper#624): a statement that fails inside a transaction aborts
        /// it, and a submit does not fail for its history.
        private Promise<SubmitAnswer> written(SubmitCommand command, Past past) {
            return connector.transactional(transaction -> sourceHeld(transaction, command.source()).flatMap(_ -> submitted(transaction,
                                                                                                                           command,
                                                                                                                           past)));
        }

        private Promise<Unit> sourceHeld(SqlConnector transaction, String sha256) {
            return Blobs.touch(transaction, sha256).flatMap(touched -> touched > 0
                                                                       ? Promise.success(Unit.unit())
                                                                       : NoSuchSource.noSuchSource(sha256).promise());
        }

        private Promise<SubmitAnswer> submitted(SqlConnector transaction, SubmitCommand command, Past past) {
            return clockAndFleet(transaction).flatMap((clock, fleet) -> priority(transaction,
                                                                                 command.parent().or(command.lane())).flatMap(priority -> command.submission(priority,
                                                                                                                                                             clock,
                                                                                                                                                             fleet)
                                                                                                                                                 .async())
                                                                                .flatMap(submission -> decided(transaction,
                                                                                                               submission,
                                                                                                               command,
                                                                                                               fleet,
                                                                                                               clock,
                                                                                                               past)));
        }

        private Promise<Integer> priority(SqlConnector transaction, String lane) {
            return transaction.queryOptional(LANE_PRIORITY,
                                             row -> row.getInt("priority"),
                                             lane)
                              .map(found -> found.or(DEFAULT_PRIORITY));
        }

        private Promise<SubmitAnswer> decided(SqlConnector transaction,
                                              Submission submission,
                                              SubmitCommand command,
                                              Fleet fleet,
                                              ReadClock clock,
                                              Past past) {
            return candidates(transaction, submission, fleet, clock).map(found -> Dedup.target(submission.dedupKey(),
                                                                                               found,
                                                                                               fleet,
                                                                                               clock))
                             .flatMap(hit -> hit.fold(() -> admitted(transaction, submission, command, fleet, past),
                                                      target -> Promise.success(SubmitAnswer.dedupOf(target))));
        }

        private Promise<List<Candidate>> candidates(SqlConnector transaction,
                                                    Submission submission,
                                                    Fleet fleet,
                                                    ReadClock clock) {
            return Parsing.optionally(submission.dedupKey(),
                                      key -> ProtocolJson.mapper().writeAsString(key))
                          .async()
                          .flatMap(key -> key.fold(() -> Promise.success(List.<Stored> of()),
                                                   text -> dedupRows(transaction, text)))
                          .map(rows -> candidatesOf(rows, fleet, clock));
        }

        /// An unreadable row is no dedup target (#556, FER): the submit books a new ticket, and reading it raised the alarm.
        private static Promise<List<Stored>> dedupRows(SqlConnector transaction, String key) {
            return transaction.queryList(BY_DEDUP_KEY,
                                         RowRead.readingWithChain(TicketRows::stored),
                                         key)
                              .map(reads -> reads.stream()
                                                 .flatMap(RowRead::decodedOnly)
                                                 .toList());
        }

        /// A stored ticket as a dedup target: its lazy rows applied, its verdict computed on read (VR1) when it has one.
        private static List<Candidate> candidatesOf(List<Stored> rows, Fleet fleet, ReadClock clock) {
            return rows.stream()
                       .map(row -> target(row.withTicket(row.ticket().viewed(clock)),
                                          fleet,
                                          clock))
                       .flatMap(Option::stream)
                       .toList();
        }

        /// FER (#556): a row whose verdict cannot be computed is no dedup target, so the submit books a new ticket; its id raises
        /// `ticket-unreadable`.
        private static Option<Candidate> target(Stored row, Fleet fleet, ReadClock clock) {
            var id = row.ticket().id().text();

            return candidate(row, fleet, clock).onFailure(cause -> UnreadableRows.unserved(id, cause))
                            .option();
        }

        private static Result<Candidate> candidate(Stored row, Fleet fleet, ReadClock clock) {
            return Reading.served(row.ticket(),
                                  row.record(),
                                  fleet,
                                  clock)
                          .map(beside -> Candidate.candidate(row.ticket(),
                                                             beside.verdict()));
        }

        /// Admission checks what was asked (#576): a run killed below it is booked again at it, so some host must be able to hold it.
        private Promise<SubmitAnswer> admitted(SqlConnector transaction,
                                               Submission submission,
                                               SubmitCommand command,
                                               Fleet fleet,
                                               Past past) {
            return Admission.admissible(submission, fleet)
                            .async()
                            .flatMap(admissible -> inserted(transaction,
                                                            past.learned().applied(admissible),
                                                            command,
                                                            past));
        }

        private Promise<SubmitAnswer> inserted(SqlConnector transaction,
                                               Submission submission,
                                               SubmitCommand command,
                                               Past past) {
            return TicketRows.insertParameters(submission,
                                               command.lane(),
                                               command.parent(),
                                               past.learned().stored(),
                                               past.times().small(submission.spec(),
                                                                  submission.budget()))
                             .async()
                             .flatMap(parameters -> transaction.update(TicketRows.INSERT, parameters))
                             .map(_ -> SubmitAnswer.created(submission.id(),
                                                            past.usual()));
        }

        private Promise<List<RowRead<Stored>>> rows(ListQuery query) {
            var where = query.sql();

            return connector.queryList(TicketRows.SELECT + where.text(),
                                       RowRead.readingWithChain(TicketRows::stored),
                                       where.parameters().toArray());
        }

        private Promise<TicketServed> cancelled(SqlConnector transaction, Stored stored, String requestLane) {
            return clockAndFleet(transaction).flatMap((clock, fleet) -> transition(stored, requestLane, clock).async()
                                                                                  .flatMap(next -> written(transaction,
                                                                                                           next))
                                                                                  .flatMap(next -> TicketServed.served(next,
                                                                                                                       fleet,
                                                                                                                       clock).async()));
        }

        private static Result<Stored> transition(Stored stored, String requestLane, ReadClock clock) {
            return stored.ticket()
                         .lapsedThenCancelledBy(stored.lane(),
                                                stored.parent(),
                                                requestLane,
                                                clock)
                         .map(stored::withTicket);
        }

        private static Promise<Stored> written(SqlConnector transaction, Stored stored) {
            return TicketRows.stateParameters(stored.ticket())
                             .async()
                             .flatMap(parameters -> transaction.update(TicketRows.UPDATE_STATE, parameters))
                             .map(_ -> stored);
        }

        private Promise<TicketServed> serve(SqlConnector reader, Stored stored) {
            return clockAndFleet(reader).flatMap((clock, fleet) -> TicketServed.served(stored, fleet, clock).async())
                                .flatMap(served -> stored.ticket()
                                                         .submission()
                                                         .rebook()
                                                         .fold(() -> Promise.success(served),
                                                               link -> summaryOf(reader,
                                                                                 link.of()).map(served::withFailedBefore)));
        }

        /// The summary of the run of `original`, an empty one when it has no record or this release cannot read its row.
        private Promise<Summary> summaryOf(SqlConnector reader, TicketId original) {
            return reader.queryOptional(BY_ID,
                                        RowRead.readingWithChain(TicketRows::stored),
                                        original.text())
                         .map(found -> found.stream()
                                            .flatMap(RowRead::decodedOnly)
                                            .flatMap(stored -> stored.record()
                                                                     .stream())
                                            .map(TicketRecord::summary)
                                            .findFirst()
                                            .orElseGet(Summary::empty));
        }

        private Promise.Mapper2<ReadClock, Fleet> clockAndFleet(SqlConnector reader) {
            return Promise.all(readClock(), HostRows.fleet(reader));
        }

        private Promise<ReadClock> readClock() {
            return ControllerClock.read().async();
        }
    }
}

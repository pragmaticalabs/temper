package org.pragmatica.temper.v2.temperd.tickets;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.HostSilence;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Reading;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketListing;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.temperd.rows.TicketRows.Stored;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.BadRequest;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.NoSuchTicket;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.Parsing;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// The Tickets slice (design 11.1), read side: one ticket with its record, verdict and cause (VR1, VR9: computed by the core's
/// [Reading] on every read, never stored), the list with `lane`, `host`, `state` and `since` (sealed and ingested tickets
/// included: [TicketListing]), and `cancel` (the core's [Ticket#cancelled], acting on `OFFERED` without the agent). Every rule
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

    /// The command of [#cancel]: which ticket.
    record CancelCommand(TicketId id) {
        public static CancelCommand cancelCommand(TicketId id) {
            return new CancelCommand(id);
        }
    }

    /// The question of [#list], every part parsed: `lane` is the lane the ticket was submitted to, `host` the host a live
    /// ticket is offered to or runs on (MARKED GUESS: a sealed or ingested ticket has no host here), `state` one of
    /// `WAITING`, `OFFERED`, `RUNNING`, `SEALED`, `INGESTED`, `since` the submit time a ticket is at or after.
    record ListQuery(Option<String> lane, Option<HostName> host, Option<String> state, Option<UtcInstant> since) {
        public static ListQuery listQuery(Option<String> lane,
                                          Option<HostName> host,
                                          Option<String> state,
                                          Option<UtcInstant> since) {
            return new ListQuery(lane, host, state, since);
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

    /// A ticket as served: the row, its spec (immutable since submit, VR1), the record when one is stored, and the verdict and
    /// cause the core computes beside them (both present or both absent). `state` is the displayed state: a `RUNNING` ticket on
    /// a silent host reads `RUNNING(host-silent: <cause>)` (IB5).
    record TicketServed(String id,
                        String state,
                        String lane,
                        long lastSeq,
                        int priority,
                        UtcInstant submittedAt,
                        UtcInstant deadline,
                        long budget,
                        Option<String> pin,
                        String source,
                        Spec spec,
                        Option<TicketRecord> record,
                        Option<Verdict> verdict,
                        Option<TicketCause> cause) {
        private static final UtcInstant EPOCH = UtcInstant.fromWire("1970-01-01T00:00:00Z");

        public static TicketServed ticketServed(String id,
                                                String state,
                                                String lane,
                                                long lastSeq,
                                                int priority,
                                                UtcInstant submittedAt,
                                                UtcInstant deadline,
                                                long budget,
                                                Option<String> pin,
                                                String source,
                                                Spec spec,
                                                Option<TicketRecord> record,
                                                Option<Verdict> verdict,
                                                Option<TicketCause> cause) {
            return new TicketServed(id,
                                    state,
                                    lane,
                                    lastSeq,
                                    priority,
                                    submittedAt,
                                    deadline,
                                    budget,
                                    pin,
                                    source,
                                    spec,
                                    record,
                                    verdict,
                                    cause);
        }

        static Result<TicketServed> served(Stored stored, Fleet fleet, ReadClock clock) {
            var ticket = stored.ticket().lapsed(clock);

            return Reading.served(ticket,
                                  stored.record(),
                                  fleet,
                                  clock)
                          .map(beside -> assembled(stored,
                                                   ticket,
                                                   beside,
                                                   HostSilence.displayState(ticket, fleet, clock)));
        }

        static Result<List<TicketServed>> listed(List<Stored> rows, ListQuery query, Fleet fleet, ReadClock clock) {
            var byId = rows.stream()
                           .map(row -> row.withTicket(row.ticket().lapsed(clock)))
                           .collect(Collectors.toMap(row -> row.ticket()
                                                               .id(),
                                                     row -> row));
            var matching = TicketListing.since(byId.values()
                                                   .stream()
                                                   .map(Stored::ticket)
                                                   .filter(query::matches)
                                                   .toList(),
                                               query.since().or(EPOCH));

            return Result.allOf(matching.stream().map(ticket -> served(byId.get(ticket.id()),
                                                                       fleet,
                                                                       clock)));
        }

        private static TicketServed assembled(Stored stored, Ticket ticket, Reading.Served beside, String displayed) {
            var submission = ticket.submission();

            return ticketServed(ticket.id().text(),
                                displayed,
                                stored.lane(),
                                ticket.lastSeq(),
                                submission.priority(),
                                submission.submittedAt(),
                                submission.deadline(),
                                submission.budget(),
                                submission.pin().map(HostName::text),
                                submission.source(),
                                submission.spec(),
                                stored.record(),
                                beside.verdict(),
                                beside.cause());
        }
    }

    Promise<Option<TicketServed>> ticket(TicketQuery query);
    Promise<List<TicketServed>> list(ListQuery query);
    Promise<TicketServed> cancel(CancelCommand command);

    static Tickets tickets(@Sql SqlConnector connector) {
        return new tickets(connector, Instant.now());
    }

    /// `startedAt` is the start of this running process: the other time every derived state is read against (IB5).
    record tickets(SqlConnector connector, Instant startedAt) implements Tickets {
        private static final String BY_ID = TicketRows.SELECT + " WHERE t.id = ?";
        private static final String BY_LANE = TicketRows.SELECT + " WHERE t.lane = ?";
        private static final String LOCKED_BY_ID = BY_ID + " FOR UPDATE OF t";

        @Override
        public Promise<Option<TicketServed>> ticket(TicketQuery query) {
            return connector.queryOptional(BY_ID,
                                           TicketRows::stored,
                                           query.id().text())
                            .flatMap(found -> found.fold(() -> Promise.success(Option.<TicketServed> none()),
                                                         stored -> serve(connector, stored).map(Option::some)));
        }

        @Override
        public Promise<List<TicketServed>> list(ListQuery query) {
            return rows(query).flatMap(rows -> clockAndFleet(connector).flatMap((clock, fleet) -> TicketServed.listed(rows,
                                                                                                                      query,
                                                                                                                      fleet,
                                                                                                                      clock).async()));
        }

        @Override
        public Promise<TicketServed> cancel(CancelCommand command) {
            return connector.transactional(transaction -> transaction.queryOptional(LOCKED_BY_ID,
                                                                                    TicketRows::stored,
                                                                                    command.id().text())
                                                                     .flatMap(found -> found.async(NoSuchTicket.noSuchTicket(command.id())))
                                                                     .flatMap(stored -> cancelled(transaction, stored)));
        }

        private Promise<List<Stored>> rows(ListQuery query) {
            return query.lane()
                        .fold(() -> connector.queryList(TicketRows.SELECT, TicketRows::stored),
                              lane -> connector.queryList(BY_LANE, TicketRows::stored, lane));
        }

        private Promise<TicketServed> cancelled(SqlConnector transaction, Stored stored) {
            return clockAndFleet(transaction).flatMap((clock, fleet) -> transition(stored, clock).async()
                                                                                  .flatMap(next -> written(transaction,
                                                                                                           next))
                                                                                  .flatMap(next -> TicketServed.served(next,
                                                                                                                       fleet,
                                                                                                                       clock).async()));
        }

        private static Result<Stored> transition(Stored stored, ReadClock clock) {
            return stored.ticket()
                         .lapsed(clock)
                         .cancelled(clock.now())
                         .map(stored::withTicket);
        }

        private static Promise<Stored> written(SqlConnector transaction, Stored stored) {
            return TicketRows.stateParameters(stored.ticket())
                             .async()
                             .flatMap(parameters -> transaction.update(TicketRows.UPDATE_STATE, parameters))
                             .map(_ -> stored);
        }

        private Promise<TicketServed> serve(SqlConnector reader, Stored stored) {
            return clockAndFleet(reader).flatMap((clock, fleet) -> TicketServed.served(stored, fleet, clock).async());
        }

        private Promise.Mapper2<ReadClock, Fleet> clockAndFleet(SqlConnector reader) {
            return Promise.all(readClock(), HostRows.fleet(reader));
        }

        private Promise<ReadClock> readClock() {
            return Result.all(UtcInstant.utcInstant(startedAt),
                              UtcInstant.utcInstant(Instant.now()))
                         .map(ReadClock::readClock)
                         .async();
        }
    }
}

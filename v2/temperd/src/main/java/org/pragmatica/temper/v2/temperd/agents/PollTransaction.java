package org.pragmatica.temper.v2.temperd.agents;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.ControllerError.LocalAlarmsOutOfBound;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.LocalAlarms;
import org.pragmatica.temper.v2.controller.Overbook;
import org.pragmatica.temper.v2.controller.PollRound;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.PollRound.Gone;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Statement.Revocation;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollRequest;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.HostRows.Stored;
import org.pragmatica.temper.v2.temperd.rows.RepoRows;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;
import org.pragmatica.temper.v2.temperd.rows.UnreadableRow;
import org.pragmatica.temper.v2.temperd.rows.RowRead;


/// One `POST /agent/v1/poll` in ONE transaction. C-QUEUE-CONVOY (v2), G-S4: the work under any lock is O(1) in the queue's length, and no
/// grant waits for a particular poll to win a race. Lock order, the one every writer of these tables keeps (hosts, then tickets):
/// 1. the polling host's OWN `hosts` row `FOR UPDATE` (this serialises the polls of one host, so each answers its own `answer_seq` once);
///    the other hosts are read without a lock, stale by at most one poll, which is safe because every offer is confirmed by the row's claim (4);
/// 2. the tickets this poll must write for a reason of its own, `FOR UPDATE` in id order: the ids it reports, the rows `RUNNING` or `OFFERED` on
///    its host, and (`SKIP LOCKED`, a row another transaction holds is that transaction's) the `OFFERED` rows of the other hosts, which this poll
///    may lapse; their number is bounded by the hosts' capacity, not by the queue;
/// 3. the candidates for an offer, read WITHOUT a lock: the first `SCAN_CAP` `WAITING` rows in the walk's order (the reservation is the first
///    ticket that fits no host, so the head is read as it is) and the first `SCAN_CAP` that the polling host can take (not pinned elsewhere,
///    `budget <= free`: a ticket past the head's cap is not starved behind wider ones);
/// 4. the rows the round changed out of those candidates (an offer, an expiry) are claimed `FOR UPDATE SKIP LOCKED` and must read as the round read them;
///    a claim that finds one held or changed (another poll took it, a cancel sealed it) re-reads the candidates without it, so two polls offering
///    concurrently take different tickets, the oldest ticket nobody holds is granted first, and no poll waits for a lock on a ticket.
/// The rules are `PollRound`'s; this class reads the rows, calls it, and writes what it changed: the host, the changed tickets, the audit line
/// of every revocation.
/// MARKED GUESSES: a host with no row is inserted `NEW` with `H_nominal` = its reported `H` (the Fleet slice may pre-create it); the
/// controller's start is `ControllerClock`'s (the process start); a revocation is audited on every poll that states it. The clock of the poll
/// is read after the locks of (1) and (2) are held and again on every re-read, so a wait for them never leaves the offers and the CAS on an older
/// time. A `WAITING` ticket past its deadline seals `EXPIRED` when a poll reads it among the candidates; deeper in the queue it reads as expired
/// (`Ticket.lapsed` on every read) and is sealed when it reaches the head.
sealed interface PollTransaction {
    /// The scan cap K of one poll's candidate read (each of the two sets). It is a knob; what governs it: the longest run of tickets at the head of
    /// the order that the fleet may hold back (a head wider than any host's free reserves a host; the tickets behind it that fit stay candidates through
    /// the second set), against what a poll reads and parses under its host's lock (K rows twice, no lock on them). Raise it when a reservation's
    /// walk needs more of the head; lower it when the poll's own cost shows in the slot-fill measure of SlotFillIndependentOfQueueLengthHttpTest.
    int SCAN_CAP = 64;
    /// Re-reads after a lost claim before a poll answers with no new offer: each re-read follows another transaction's commit of a candidate, so
    /// the number of rounds is bounded by the hosts that poll at once, not by the queue.
    int MAX_REREADS = 8;

    /// `WalkOrder`'s head start of a quick job in SQL, no time for any other. It is in the key of the index `tickets_waiting_order` (V015) word for word, so its
    /// numbers are literals; `WalkOrderInSqlTest` holds it equal to the Java rule and to the index.
    String HEAD_START = "(CASE WHEN t.priority < 5 AND t.budget <= 6442450944 AND t.spec->'exclusive' = 'false'::jsonb"
                      + " AND jsonb_typeof(t.spec->'run_deadline_seconds') = 'number' AND t.spec->'run_deadline_seconds' <= '2700'::jsonb"
                      + " AND (t.spec->'kind' = '\"mutate\"'::jsonb"
                      + " OR (t.spec->'kind' = '\"build\"'::jsonb AND t.spec->'tests' <> '[]'::jsonb AND t.spec->'its' = '[]'::jsonb))"
                      + " THEN interval '60 minutes' ELSE interval '0 minutes' END)";

    /// The walk's order, `WalkOrder.ORDER` in SQL. The time is taken in UTC because an index takes only an expression that no session setting changes.
    String WALK = " ORDER BY t.priority DESC, ((t.submitted_at AT TIME ZONE 'UTC') - " + HEAD_START + "), t.id";
    String ORDER = WALK + " LIMIT " + SCAN_CAP;

    String OWN_ROWS = " WHERE t.id = ANY (string_to_array(?, ',')) OR (t.state IN ('RUNNING', 'OFFERED') AND t.state_detail->>'host' = ?)"
                    + " ORDER BY t.id FOR UPDATE";

    String OTHER_OFFERS = " WHERE t.state = 'OFFERED' AND t.state_detail->>'host' <> ? ORDER BY t.id FOR UPDATE SKIP LOCKED";

    /// The jobs of the other hosts, as committed: the walk reads their fixed ports, and nothing here writes them.
    String OTHER_JOBS = " WHERE t.state = 'RUNNING' AND t.state_detail->>'host' <> ? ORDER BY t.id";
    String NOT_LOST = " AND t.id <> ALL (string_to_array(?, ','))";
    String HEAD = " WHERE t.state = 'WAITING'" + NOT_LOST + ORDER;
    /// What an open host may take. A closed one may take only what names it ([#taking]): the rest would fill its page and hide its check (`temper builder open`).
    String UNPINNED_OR_ITS_OWN = "(t.pin IS NULL OR t.pin = ?)";
    String FITTING = " WHERE t.state = 'WAITING' AND " + UNPINNED_OR_ITS_OWN + " AND t.budget <= ?" + NOT_LOST + ORDER;

    /// temper#624: what the small slot of this host can take; read only for a host whose switch is on and whose slot has room.
    String SLOT_FITTING = " WHERE t.state = 'WAITING' AND " + UNPINNED_OR_ITS_OWN
                        + " AND t.slot_small AND t.budget <= ?" + NOT_LOST + ORDER;

    /// temper#624: when a job of the slot started, written once at its accept and only read for counting.
    String SLOT_STARTED = "UPDATE tickets SET slot_started_at = ?::timestamptz WHERE id = ANY (string_to_array(?, ',')) AND slot_started_at IS NULL";

    /// temper#624: the first time the slot held a ticket up, for reading only; no rule reads it. A row another transaction holds is
    /// skipped, so this can neither wait for another poll nor deadlock with it; the next poll writes it.
    String HELD_BY_SLOT = "UPDATE tickets SET slot_held_at = ?::timestamptz WHERE id IN (SELECT id FROM tickets"
                        + " WHERE id = ANY (string_to_array(?, ',')) AND slot_held_at IS NULL ORDER BY id FOR UPDATE SKIP LOCKED)";

    String CLAIM = " WHERE t.id = ANY (string_to_array(?, ',')) AND t.state = 'WAITING' ORDER BY t.id FOR UPDATE SKIP LOCKED";

    /// The problem detail of a refused poll whose cause may quote the body: the status text, nothing of the body.
    String GENERIC_DETAIL = "Bad Request";

    /// The poll as read: who and what. The poll is admitted only when its local alarms are inside the intake's bounds ([LocalAlarms]).
    record Parsed(HostName host, PollBody poll) {
        static Parsed parsed(HostName host, PollBody poll) {
            return new Parsed(host, poll);
        }
    }

    /// The rows the transaction holds locked before it reads its candidates: the hosts as the poll read them and the tickets of (2).
    /// `elsewhere` are the other hosts' `RUNNING` rows, not locked and never written. `rows` are the decodable ones: an unreadable row (#556) is held apart
    /// and never written. `withheld` is the budget of the polling host's
    /// unreadable fresh offers that the poll does not list as accepted, so the agent's `free` does not count it yet.
    record Held(Parsed parsed, List<Stored> hosts, List<Ticket> rows, List<Ticket> elsewhere, long withheld) {
        static Held held(Parsed parsed, List<Stored> hosts, List<Ticket> rows, List<Ticket> elsewhere, long withheld) {
            return new Held(parsed, hosts, rows, elsewhere, withheld);
        }

        long offerableFree() {
            return Math.max(0,
                            parsed.poll().free() - withheld);
        }

        boolean open() {
            return hosts.stream()
                        .map(Stored::host)
                        .anyMatch(host -> host.name()
                                              .equals(parsed.host()) && host.state() == HostState.ACTIVE);
        }

        /// The room of the small slot this poll may fill: none unless the host's switch is on and the poll states room above 0.
        Option<Long> slotRoom() {
            var switched = hosts.stream()
                                .map(Stored::host)
                                .anyMatch(host -> host.name()
                                                      .equals(parsed.host()) && host.smallSlot());

            return parsed.poll()
                         .slotFree()
                         .filter(room -> switched && room > 0);
        }

        Set<String> ids() {
            return rows.stream()
                       .map(row -> row.id()
                                      .text())
                       .collect(Collectors.toSet());
        }
    }

    /// One read of the candidates, and the rows and clock the round used.
    record Considered(Locked locked, List<Ticket> candidates) {
        static Considered considered(Locked locked, List<Ticket> candidates) {
            return new Considered(locked, candidates);
        }

        /// The candidates as read, of the ids the round changed: what the claim must find in the table.
        List<Ticket> claims(Answered answered) {
            var changed = answered.changed().stream().map(row -> row.id()
                                                                    .text()).collect(Collectors.toSet());

            return candidates.stream()
                             .filter(row -> changed.contains(row.id().text()))
                             .toList();
        }
    }

    /// The rows the round reads (the locked ones and the candidates), and the clock read once they were.
    record Locked(Parsed parsed, List<Stored> hosts, List<Ticket> rows, ReadClock clock) {
        static Locked locked(Parsed parsed, List<Stored> hosts, List<Ticket> rows, ReadClock clock) {
            return new Locked(parsed, hosts, rows, clock);
        }

        Fleet fleet() {
            return Fleet.fleet(hosts.stream().map(Stored::host).toList());
        }

        Host host() {
            return fleet().host(parsed.host())
                        .or(Host.newHost(parsed.host(),
                                         parsed.poll().h()));
        }

        long answerSeq() {
            return Option.from(hosts.stream().filter(row -> row.host()
                                                               .name()
                                                               .equals(parsed.host())).findFirst())
                         .map(Stored::answerSeq)
                         .or(0L);
        }
    }

    /// The parameters of every statement the poll writes.
    record Writes(Object[] host, List<Object[]> tickets, List<Object[]> audit) {
        static Writes writes(Object[] host, List<Object[]> tickets, List<Object[]> audit) {
            return new Writes(host, tickets, audit);
        }
    }

    static Promise<PollReply> poll(SqlConnector connector, PollRequest request) {
        return parsed(request).fold(cause -> Promise.success(PollReply.badRequest(detail(cause))),
                                    parsed -> connector.transactional(tx -> round(tx, parsed)));
    }

    /// The problem detail of a refused poll (#238): the cause text when the cause is a bound of the intake, which names its measure, what was
    /// found and its limit by construction; any other refusal (a body that is no poll, a host name that is none) keeps the generic text, because
    /// its cause can quote a fragment of the body or the name back.
    private static String detail(Cause cause) {
        return cause instanceof LocalAlarmsOutOfBound
               ? cause.message()
               : GENERIC_DETAIL;
    }

    /// The bound is checked after the pair is joined, not inside it: `Result.all` wraps a failure in a composite cause, and the bound's own
    /// cause must reach [#detail] as it is.
    private static Result<Parsed> parsed(PollRequest request) {
        return Result.all(HostName.hostName(request.host()),
                          Wire.MAPPER.readString(request.body(),
                                                 PollBody.class))
                     .map(Parsed::parsed)
                     .flatMap(PollTransaction::bounded);
    }

    private static Result<Parsed> bounded(Parsed parsed) {
        return LocalAlarms.bounded(parsed.poll()).map(_ -> parsed);
    }

    private static Promise<PollReply> round(SqlConnector tx, Parsed parsed) {
        return tx.update(HostRows.INSERT,
                         parsed.host().text(),
                         parsed.poll().h())
                 .flatMap(_ -> hosts(tx, parsed))
                 .flatMap(hosts -> lockRows(tx, parsed, hosts))
                 .flatMap(held -> admitted(tx,
                                           held,
                                           0,
                                           Set.of()));
    }

    /// (1): the polling host's own row locked, every other host as committed.
    private static Promise<List<Stored>> hosts(SqlConnector tx, Parsed parsed) {
        return tx.queryList(HostRows.SELECT + " WHERE name = ? FOR UPDATE",
                            HostRows::stored,
                            parsed.host().text())
                 .flatMap(own -> otherHosts(tx, parsed, own));
    }

    private static Promise<List<Stored>> otherHosts(SqlConnector tx, Parsed parsed, List<Stored> own) {
        return tx.queryList(HostRows.SELECT + " WHERE name <> ? ORDER BY name",
                            HostRows::stored,
                            parsed.host().text())
                 .map(others -> byName(own, others));
    }

    private static List<Stored> byName(List<Stored> own, List<Stored> others) {
        return Stream.concat(own.stream(),
                             others.stream())
                     .sorted(Comparator.comparing(row -> row.host()
                                                            .name()
                                                            .text()))
                     .toList();
    }

    /// (2).
    private static Promise<Held> lockRows(SqlConnector tx, Parsed parsed, List<Stored> hosts) {
        return tx.queryList(TicketRows.SELECT_ROWS + OWN_ROWS,
                            RowRead.reading(TicketRows::ticket),
                            reportedIds(parsed.poll()),
                            parsed.host().text())
                 .flatMap(own -> otherOffers(tx, parsed, hosts, own));
    }

    private static Promise<Held> otherOffers(SqlConnector tx,
                                             Parsed parsed,
                                             List<Stored> hosts,
                                             List<RowRead<Ticket>> own) {
        return tx.queryList(TicketRows.SELECT_ROWS + OTHER_OFFERS,
                            RowRead.reading(TicketRows::ticket),
                            parsed.host().text())
                 .flatMap(others -> otherJobs(tx, parsed, hosts, own, others));
    }

    private static Promise<Held> otherJobs(SqlConnector tx,
                                           Parsed parsed,
                                           List<Stored> hosts,
                                           List<RowRead<Ticket>> own,
                                           List<RowRead<Ticket>> others) {
        return tx.queryList(TicketRows.SELECT_ROWS + OTHER_JOBS,
                            RowRead.reading(TicketRows::ticket),
                            parsed.host().text())
                 .flatMap(jobs -> heldAt(parsed, hosts, own, others, jobs));
    }

    private static Promise<Held> heldAt(Parsed parsed,
                                        List<Stored> hosts,
                                        List<RowRead<Ticket>> own,
                                        List<RowRead<Ticket>> others,
                                        List<RowRead<Ticket>> jobs) {
        return ControllerClock.read()
                              .async()
                              .map(clock -> Held.held(parsed,
                                                      hosts,
                                                      distinct(decoded(own),
                                                               decoded(others)),
                                                      decoded(jobs),
                                                      withheld(parsed,
                                                               own,
                                                               clock.now())));
    }

    private static List<Ticket> decoded(List<RowRead<Ticket>> reads) {
        return reads.stream()
                    .flatMap(RowRead::decodedOnly)
                    .toList();
    }

    private static long withheld(Parsed parsed, List<RowRead<Ticket>> own, UtcInstant now) {
        var accepted = parsed.poll().accepted().stream().map(entry -> entry.id()
                                                                           .value()).collect(Collectors.toSet());

        return own.stream()
                  .flatMap(RowRead::unreadableOnly)
                  .filter(row -> !accepted.contains(row.id()))
                  .mapToLong(row -> row.offeredBudget(parsed.host(),
                                                      now))
                  .sum();
    }

    /// One row per id, the first one met: a row this transaction locked in (2) twice is the same row.
    private static List<Ticket> distinct(List<Ticket> first, List<Ticket> second) {
        return Stream.concat(first.stream(),
                             second.stream())
                     .collect(Collectors.toMap(row -> row.id()
                                                         .text(),
                                               row -> row,
                                               (kept, _) -> kept,
                                               LinkedHashMap::new))
                     .values()
                     .stream()
                     .toList();
    }

    /// (3), the round, (4): `attempt` counts the re-reads after a lost claim; past `MAX_REREADS` the round runs with no candidate and so offers nothing.
    /// `lost` are the candidates an earlier claim did not win (held by another transaction, or no longer as read): the re-read leaves them out, so it
    /// reaches the oldest ticket nobody holds and never waits for a lock.
    private static Promise<PollReply> admitted(SqlConnector tx, Held held, int attempt, Set<String> lost) {
        return candidates(tx, held, attempt, lost).flatMap(candidates -> clocked(held, candidates))
                         .flatMap(considered -> answered(tx, held, considered, attempt, lost));
    }

    private static Promise<List<Ticket>> candidates(SqlConnector tx, Held held, int attempt, Set<String> lost) {
        return attempt >= MAX_REREADS
               ? Promise.success(List.of())
               : page(tx, HEAD, skipped -> new Object[]{skipped}, lost).flatMap(head -> fittingBehind(tx,
                                                                                                      held,
                                                                                                      head,
                                                                                                      lost));
    }

    private static Promise<List<Ticket>> fittingBehind(SqlConnector tx,
                                                       Held held,
                                                       List<Ticket> head,
                                                       Set<String> lost) {
        return page(tx,
                    taking(held, FITTING),
                    skipped -> new Object[]{held.parsed()
                                                .host()
                                                .text(), held.offerableFree(), skipped},
                    lost).flatMap(fitting -> slotFitting(tx, held, lost).map(small -> unheld(held,
                                                                                             head,
                                                                                             distinct(fitting, small))));
    }

    private static String taking(Held held, String fitting) {
        return held.open()
               ? fitting
               : fitting.replace(UNPINNED_OR_ITS_OWN, "t.pin = ?");
    }

    private static Promise<List<Ticket>> slotFitting(SqlConnector tx, Held held, Set<String> lost) {
        return held.slotRoom()
                   .map(room -> page(tx,
                                     taking(held, SLOT_FITTING),
                                     skipped -> new Object[]{held.parsed()
                                                                 .host()
                                                                 .text(), room, skipped},
                                     lost))
                   .or(Promise.success(List.of()));
    }

    /// The decodable rows of one candidate page. `SCAN_CAP` counts rows read, so a full page that holds unreadable rows is read again without
    /// them (#556): otherwise a page of bad rows would hide the good ones behind it for ever. Each re-read leaves out at least one more row.
    private static Promise<List<Ticket>> page(SqlConnector tx,
                                              String where,
                                              Fn1<Object[], String> parameters,
                                              Set<String> skipped) {
        return tx.queryList(TicketRows.SELECT_ROWS + where,
                            RowRead.reading(TicketRows::ticket),
                            parameters.apply(String.join(",", skipped)))
                 .flatMap(reads -> settled(tx, where, parameters, skipped, reads));
    }

    private static Promise<List<Ticket>> settled(SqlConnector tx,
                                                 String where,
                                                 Fn1<Object[], String> parameters,
                                                 Set<String> skipped,
                                                 List<RowRead<Ticket>> reads) {
        var bad = reads.stream().flatMap(RowRead::unreadableOnly).map(UnreadableRow::id).collect(Collectors.toSet());

        return reads.size() == SCAN_CAP && !bad.isEmpty()
               ? page(tx, where, parameters, union(skipped, bad))
               : Promise.success(decoded(reads));
    }

    private static List<Ticket> unheld(Held held, List<Ticket> head, List<Ticket> fitting) {
        var heldIds = held.ids();

        return distinct(head, fitting).stream()
                       .filter(row -> !heldIds.contains(row.id().text()))
                       .toList();
    }

    private static Promise<Considered> clocked(Held held, List<Ticket> candidates) {
        return ControllerClock.read()
                              .async()
                              .map(clock -> Considered.considered(Locked.locked(held.parsed(),
                                                                                held.hosts(),
                                                                                Stream.concat(held.rows().stream(),
                                                                                              candidates.stream())
                                                                                      .toList(),
                                                                                clock),
                                                                  candidates));
    }

    private static String reportedIds(PollBody poll) {
        return Stream.of(poll.accepted().stream().map(PollBody.Accepted::id),
                         poll.held().stream(),
                         poll.refused().stream().map(PollBody.Refused::id),
                         poll.unknown().stream())
                     .flatMap(ids -> ids)
                     .map(TicketId::value)
                     .reduce((left, right) -> left + "," + right)
                     .orElse("");
    }

    private static Promise<PollReply> answered(SqlConnector tx,
                                               Held held,
                                               Considered considered,
                                               int attempt,
                                               Set<String> lost) {
        var locked = considered.locked();

        return switch (PollRound.round(locked.host(),
                                       locked.parsed().poll(),
                                       locked.rows(),
                                       locked.fleet(),
                                       locked.clock(),
                                       held.withheld(),
                                       held.elsewhere())) {
            case Gone _ -> Promise.success(PollReply.gone());
            case Answered answered -> claimed(tx, considered.claims(answered)).flatMap(losses -> losses.isEmpty()
                                                                                                 ? stored(tx,
                                                                                                          locked,
                                                                                                          answered)
                                                                                                 : admitted(tx,
                                                                                                            held,
                                                                                                            attempt + 1,
                                                                                                            union(lost,
                                                                                                                  losses)));
        };
    }

    /// (4): every candidate the round changed is claimed `FOR UPDATE SKIP LOCKED` and must be, in the table, the row the round read. The result is the ids that
    /// are not: a row held by another transaction, gone, no longer `WAITING` or changed (an offer by another poll, a cancel, a lapse written by another poll).
    /// None lost means the round's offers stand; otherwise the round is read again without them.
    private static Promise<Set<String>> claimed(SqlConnector tx, List<Ticket> read) {
        return read.isEmpty()
               ? Promise.success(Set.of())
               : tx.queryList(TicketRows.SELECT_ROWS + CLAIM,
                              RowRead.reading(TicketRows::ticket),
                              read.stream().map(row -> row.id()
                                                          .text()).collect(Collectors.joining(",")))
                   .map(found -> lostFrom(read,
                                          Set.copyOf(decoded(found))));
    }

    private static Set<String> lostFrom(List<Ticket> read, Set<Ticket> found) {
        return read.stream()
                   .filter(row -> !found.contains(row))
                   .map(row -> row.id()
                                  .text())
                   .collect(Collectors.toSet());
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        return Stream.concat(first.stream(),
                             second.stream())
                     .collect(Collectors.toSet());
    }

    private static Promise<PollReply> stored(SqlConnector tx, Locked locked, Answered answered) {
        return writes(locked, answered).async()
                     .flatMap(writes -> write(tx, writes))
                     .flatMap(_ -> slotStarted(tx, locked, answered))
                     .flatMap(_ -> Rebookings.afterSeals(tx,
                                                         answered.changed(),
                                                         locked.clock().now()))
                     .flatMap(_ -> Sealing.stated(tx,
                                                  locked.parsed().host(),
                                                  locked.parsed().poll()))
                     .flatMap(acks -> heldBySlot(tx, locked, answered).flatMap(_ -> RepoRows.list(tx))
                                                .flatMap(repos -> reply(locked, answered, acks, repos)));
    }

    /// temper#624: the accept of a slot offer records when the job started; the column is written once and only read for counting.
    private static Promise<Unit> slotStarted(SqlConnector tx, Locked locked, Answered answered) {
        var ids = answered.changed()
                          .stream()
                          .filter(ticket -> runsInSlot(ticket.state()))
                          .map(ticket -> ticket.id()
                                               .value())
                          .collect(Collectors.joining(","));

        return ids.isEmpty()
               ? Promise.success(Unit.unit())
               : tx.update(SLOT_STARTED,
                           locked.clock().now().text(),
                           ids)
                   .map(_ -> Unit.unit());
    }

    private static boolean runsInSlot(TicketState state) {
        return state instanceof Running running && running.slot();
    }

    /// The last statement of the poll, so the rows it locks are held for the shortest time.
    private static Promise<Unit> heldBySlot(SqlConnector tx, Locked locked, Answered answered) {
        var ids = answered.admission().heldBySlot();

        return ids.isEmpty()
               ? Promise.success(Unit.unit())
               : tx.update(HELD_BY_SLOT,
                           locked.clock().now().text(),
                           ids.stream().map(TicketId::value).collect(Collectors.joining(",")))
                   .map(_ -> Unit.unit());
    }

    private static Result<Writes> writes(Locked locked, Answered answered) {
        return Result.all(HostRows.update(answered.host(),
                                          locked.answerSeq() + 1),
                          TicketRows.updates(answered.changed()),
                          Result.success(audit(locked, answered)))
                     .map(Writes::writes);
    }

    private static Promise<int[]> write(SqlConnector tx, Writes writes) {
        return tx.update(HostRows.UPDATE,
                         writes.host())
                 .flatMap(_ -> tx.batch(TicketRows.UPDATE,
                                        writes.tickets()))
                 .flatMap(_ -> tx.batch(TicketRows.AUDIT,
                                        writes.audit()));
    }

    private static List<Object[]> audit(Locked locked, Answered answered) {
        return answered.statement()
                       .audit()
                       .stream()
                       .map(revocation -> auditRow(locked, revocation))
                       .toList();
    }

    private static Object[] auditRow(Locked locked, Revocation revocation) {
        return new Object[]{"revoked from " + locked.parsed()
                                                    .host()
                                                    .text()
                           + " at " + locked.clock()
                                            .now()
                                            .text()
                           + ": " + revocation.rowState()
                           + "\n", revocation.id()
                                             .value()};
    }

    private static Promise<PollReply> reply(Locked locked, Answered answered, List<TicketId> acks, List<Repo> repos) {
        return Wire.MAPPER.writeAsString(answer(locked, answered, acks, repos))
                          .map(PollReply::ok)
                          .async();
    }

    /// `acks` are the ids of the records this poll states as sealed that the controller has stored ([Sealing]);
    /// `desired_agent` and `alarms` are not this lane's (the admin and the alarm slices): empty.
    /// The overbook percent is the one of the row this poll holds locked, so a change made between two polls is in the next answer (O-1224).
    private static AnswerBody answer(Locked locked, Answered answered, List<TicketId> acks, List<Repo> repos) {
        return new AnswerBody(locked.answerSeq() + 1,
                              answered.issued(),
                              answered.admission().offers(),
                              answered.statement().running(),
                              answered.statement().revoked(),
                              answered.statement().cancels(),
                              acks,
                              answered.host().memoryLimit(),
                              Option.none(),
                              List.of()).withOverbook(answered.host().overbook().map(Overbook::percent))
                                        .withSmallSlot(switched(answered.host()))
                                        .withRepos(repos);
    }

    private static Option<Boolean> switched(Host host) {
        return host.smallSlot()
               ? Option.some(true)
               : Option.none();
    }

    record unused() implements PollTransaction {}
}

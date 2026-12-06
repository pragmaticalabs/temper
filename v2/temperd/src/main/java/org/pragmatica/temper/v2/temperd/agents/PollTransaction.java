package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.LocalAlarmsOutOfBound;
import org.pragmatica.temper.v2.controller.Fleet;
import org.pragmatica.temper.v2.controller.Host;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.LocalAlarms;
import org.pragmatica.temper.v2.controller.PollRound;
import org.pragmatica.temper.v2.controller.PollRound.Answered;
import org.pragmatica.temper.v2.controller.PollRound.Gone;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.controller.Statement.Revocation;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollRequest;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.HostRows.Stored;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;


/// One `POST /agent/v1/poll` in ONE transaction, in the lock order every writer of these tables keeps: the `hosts` rows
/// `FOR UPDATE` (in name order), then the `tickets` rows the poll reads `FOR UPDATE` (in id order). Two polls therefore never
/// interleave their CAS on one offer: the second reads the row the first committed. The rules are `PollRound`'s; this class reads
/// the rows, calls it, and writes what it changed: the host, the changed tickets, the audit line of every revocation.
/// MARKED GUESSES: a host with no row is inserted `NEW` with `H_nominal` = its reported `H` (the Fleet slice may pre-create it);
/// the controller's start is `ControllerClock`'s (the process start); a revocation is audited on every poll that states it. The clock
/// of the poll is read after the `hosts` and `tickets` locks are held, so a wait for them never leaves the offers and the CAS on
/// an older time.
sealed interface PollTransaction {
    String ROWS_WHERE = " WHERE id = ANY (string_to_array(?, ',')) OR state IN ('WAITING', 'OFFERED')"
                      + " OR (state = 'RUNNING' AND state_detail->>'host' = ?) ORDER BY id FOR UPDATE";

    /// The problem detail of a refused poll whose cause may quote the body: the status text, nothing of the body.
    String GENERIC_DETAIL = "Bad Request";

    /// The poll as read: who and what. The poll is admitted only when its local alarms are inside the intake's bounds ([LocalAlarms]).
    record Parsed(HostName host, PollBody poll) {
        static Parsed parsed(HostName host, PollBody poll) {
            return new Parsed(host, poll);
        }
    }

    /// The rows the transaction holds locked, and the clock read once they were.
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
                 .flatMap(_ -> tx.queryList(HostRows.SELECT + " ORDER BY name FOR UPDATE", HostRows::stored))
                 .flatMap(hosts -> lockRows(tx, parsed, hosts))
                 .flatMap(locked -> answered(tx, locked));
    }

    private static Promise<Locked> lockRows(SqlConnector tx, Parsed parsed, List<Stored> hosts) {
        return tx.queryList(TicketRows.SELECT_ROWS + ROWS_WHERE,
                            TicketRows::ticket,
                            reportedIds(parsed.poll()),
                            parsed.host().text())
                 .flatMap(rows -> clocked(parsed, hosts, rows));
    }

    private static Promise<Locked> clocked(Parsed parsed, List<Stored> hosts, List<Ticket> rows) {
        return ControllerClock.read()
                              .async()
                              .map(clock -> Locked.locked(parsed, hosts, rows, clock));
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

    private static Promise<PollReply> answered(SqlConnector tx, Locked locked) {
        return switch (PollRound.round(locked.host(),
                                       locked.parsed().poll(),
                                       locked.rows(),
                                       locked.fleet(),
                                       locked.clock())) {
            case Gone _ -> Promise.success(PollReply.gone());
            case Answered answered -> stored(tx, locked, answered);
        };
    }

    private static Promise<PollReply> stored(SqlConnector tx, Locked locked, Answered answered) {
        return writes(locked, answered).async()
                     .flatMap(writes -> write(tx, writes))
                     .flatMap(_ -> Sealing.stated(tx,
                                                  locked.parsed().host(),
                                                  locked.parsed().poll()))
                     .flatMap(acks -> reply(locked, answered, acks));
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

    private static Promise<PollReply> reply(Locked locked, Answered answered, List<TicketId> acks) {
        return Wire.MAPPER.writeAsString(answer(locked, answered, acks))
                          .map(PollReply::ok)
                          .async();
    }

    /// `acks` are the ids of the records this poll states as sealed that the controller has stored ([Sealing]); `H_ctl_override`,
    /// `desired_agent` and `alarms` are not this lane's (the admin and the alarm slices): empty.
    private static AnswerBody answer(Locked locked, Answered answered, List<TicketId> acks) {
        return new AnswerBody(locked.answerSeq() + 1,
                              answered.issued(),
                              answered.admission().offers(),
                              answered.statement().running(),
                              answered.statement().revoked(),
                              answered.statement().cancels(),
                              acks,
                              Option.none(),
                              Option.none(),
                              List.of());
    }

    record unused() implements PollTransaction {}
}

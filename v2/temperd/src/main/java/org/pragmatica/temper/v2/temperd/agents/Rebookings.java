package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.RebookLink;
import org.pragmatica.temper.v2.controller.Rebooks;
import org.pragmatica.temper.v2.controller.Rebooks.SealCause;
import org.pragmatica.temper.v2.controller.Submission;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.Rebook;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.temperd.rows.HostRows;
import org.pragmatica.temper.v2.temperd.rows.RunTimes;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;


/// #538, C-T538: the writes of a re-book, in the transaction of the seal that causes it (an upload that stores a record, or a poll that seals a ticket the
/// controller loses), so a seal and its one re-book commit together. The original is claimed with `rebooked_as` first; the partial unique index of V011 and
/// the claim's `rebooked_as IS NULL` mean a second writer finds the claim taken and inserts nothing. The re-book copies the original's spec, lane and parent
/// from its row (its budget is the submission's: the original's, or what was asked, temper#576); a re-book never re-books, its own re-bookable seal is marked `rebook_final` for the alarm.
/// A seal that is a result, by a failed testcase (#553) or by a script's own non-zero exit (#550), writes nothing here (`SealCause.rebook`).
sealed interface Rebookings {
    String CLAIM = "UPDATE tickets SET rebooked_as = ? WHERE id = ? AND rebooked_as IS NULL";

    String INSERT = "INSERT INTO tickets(id, spec, priority, submitted_at, deadline, budget, pin, source, dedup_key, last_seq, state, state_detail, lane, parent,"
                  + " rebook_of, rebook_avoid, rebook_hard, slot_small)"
                  + " SELECT ?, spec, priority, ?, ?, ?, pin, source, NULL, 0, ?, ?::jsonb, lane, parent, id, NULLIF(?, ''), ?, ? FROM tickets WHERE id = ?";

    /// ACTIVE hosts other than the one the original ran on (all of them when it kept no host); a disk re-book needs one that builds the spec (C-T538
    /// ruling 2026-12-22, temper#565).
    String OTHER_HOSTS = HostRows.SELECT + " WHERE state = 'ACTIVE' AND name <> ?";
    String FINAL = "UPDATE tickets SET rebook_final = TRUE WHERE id = ?";

    /// The host seal: `ticket` was ingested from `record`, which ran on `host`.
    static Promise<Unit> afterRecord(SqlConnector tx,
                                     Ticket ticket,
                                     TicketRecord record,
                                     HostName host,
                                     UtcInstant now) {
        return Rebooks.causeOf(ticket, record)
                      .async()
                      .flatMap(seal -> decided(tx,
                                               ticket,
                                               seal,
                                               Option.some(host),
                                               now));
    }

    /// The controller's own seals among `changed` (`LOST(agent-unknown | host-retired)`): the row keeps no host, so none is avoided.
    static Promise<Unit> afterSeals(SqlConnector tx, List<Ticket> changed, UtcInstant now) {
        return changed.stream()
                      .filter(ticket -> ticket.state() instanceof Sealed)
                      .reduce(Promise.success(Unit.unit()),
                              (done, ticket) -> done.flatMap(_ -> decided(tx,
                                                                          ticket,
                                                                          Rebooks.causeOf(ticket),
                                                                          Option.none(),
                                                                          now)),
                              (first, _) -> first);
    }

    private static Promise<Unit> decided(SqlConnector tx,
                                         Ticket ticket,
                                         SealCause seal,
                                         Option<HostName> ranOn,
                                         UtcInstant now) {
        return Rebooks.exhausted(ticket, seal)
               ? tx.update(FINAL,
                           ticket.id().text())
                   .map(_ -> Unit.unit())
               : Rebooks.replacing(ticket, seal, ranOn, now).fold(() -> Promise.success(Unit.unit()),
                                                                  booked -> booked.async()
                                                                                  .flatMap(submission -> placed(tx,
                                                                                                                ticket,
                                                                                                                submission,
                                                                                                                seal,
                                                                                                                ranOn)));
    }

    /// A disk re-book (never onto the host it ran on) needs another ACTIVE host that builds its spec: with none no second ticket is made, the original seals final and
    /// `rebook-no-host(<id>)` opens (`rebook_final` on a row that is not a re-book). Every other class is placed by Admission, which prefers another host.
    private static Promise<Unit> placed(SqlConnector tx,
                                        Ticket ticket,
                                        Submission submission,
                                        SealCause seal,
                                        Option<HostName> ranOn) {
        return seal.rebook() == Rebook.OTHER_HOST
               ? diskPlaced(tx, ticket, submission, seal, ranOn)
               : claimed(tx, ticket, submission, seal);
    }

    private static Promise<Unit> diskPlaced(SqlConnector tx,
                                            Ticket ticket,
                                            Submission submission,
                                            SealCause seal,
                                            Option<HostName> ranOn) {
        return otherHost(tx, ticket, ranOn).flatMap(found -> found
                                                             ? claimed(tx, ticket, submission, seal)
                                                             : stranded(tx, ticket));
    }

    private static Promise<Boolean> otherHost(SqlConnector tx, Ticket ticket, Option<HostName> ranOn) {
        return tx.queryList(OTHER_HOSTS,
                            HostRows::stored,
                            ranOn.map(HostName::text).or(""))
                 .map(others -> others.stream()
                                      .anyMatch(other -> other.host()
                                                              .builds(ticket.submission().spec())));
    }

    private static Promise<Unit> stranded(SqlConnector tx, Ticket ticket) {
        return tx.update(FINAL,
                         ticket.id().text())
                 .map(_ -> Unit.unit());
    }

    private static Promise<Unit> claimed(SqlConnector tx, Ticket ticket, Submission submission, SealCause seal) {
        return tx.update(CLAIM,
                         submission.id().text(),
                         ticket.id().text())
                 .flatMap(taken -> taken == 1
                                   ? inserted(tx, ticket, submission, seal)
                                   : Promise.success(Unit.unit()));
    }

    private static Promise<Unit> inserted(SqlConnector tx, Ticket ticket, Submission submission, SealCause seal) {
        return runTimes(tx, submission, seal).flatMap(times -> StateCodec.encode(Waiting.waiting())
                                                                         .async()
                                                                         .flatMap(waiting -> written(tx,
                                                                                                     ticket,
                                                                                                     submission,
                                                                                                     waiting,
                                                                                                     times.small(submission.spec(),
                                                                                                                 submission.budget()))));
    }

    /// A re-book after a memory kill is never small; every other one computes it as a submit does (temper#624). The read is in
    /// the seal's transaction: unlike a submit's, a database failure here fails the seal as any other statement of it would.
    private static Promise<RunTimes.History> runTimes(SqlConnector tx, Submission submission, SealCause seal) {
        return memoryKill(seal.cause())
               ? Promise.success(RunTimes.History.UNREADABLE)
               : RunTimes.history(tx,
                                  Option.some(submission.spec()));
    }

    private static boolean memoryKill(TicketCause cause) {
        return cause == TicketCause.OOM || cause == TicketCause.OOM_OWN || cause == TicketCause.OOM_JVM;
    }

    private static Promise<Unit> written(SqlConnector tx,
                                         Ticket ticket,
                                         Submission submission,
                                         StateCodec.Columns waiting,
                                         boolean small) {
        var link = submission.rebook();

        return tx.update(INSERT,
                         submission.id().text(),
                         submission.submittedAt().value(),
                         submission.deadline().value(),
                         submission.budget(),
                         waiting.state(),
                         waiting.detail(),
                         link.flatMap(RebookLink::avoid).map(HostName::text).or(""),
                         link.map(RebookLink::hard).or(false),
                         small,
                         ticket.id().text())
                 .map(_ -> Unit.unit());
    }

    record unused() implements Rebookings {}
}

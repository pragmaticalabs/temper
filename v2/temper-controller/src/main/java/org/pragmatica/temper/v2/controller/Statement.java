package org.pragmatica.temper.v2.controller;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;

/// IB1 step 3 and §5.1: what an answer states about the ids its poll reported. Each reported id (`accepted[]`, then `held[]`)
/// is stated from its own row: in `running` when the row is `RUNNING` on the caller's host and epoch, in `revoked` when the row
/// says anything else. An id whose row the controller cannot read is stated in neither list: absence is never revocation.
/// `running` also lists every id `RUNNING` on the caller's epoch, so an id the agent has lost is found (IB2 `unknown[]`).
/// `audit` is each revocation with the row state that caused it (the ticket's audit column), `revokedHeld` the revoked ids the
/// poll listed in `held[]` (alarm `revoked-held`), `cancels` the running ids whose row has `cancel_requested`.
public record Statement(List<TicketId> running,
                        List<TicketId> revoked,
                        List<Revocation> audit,
                        List<TicketId> revokedHeld,
                        List<TicketId> cancels) {
    public static Statement statement(List<TicketId> running,
                                      List<TicketId> revoked,
                                      List<Revocation> audit,
                                      List<TicketId> revokedHeld,
                                      List<TicketId> cancels) {
        return new Statement(List.copyOf(running),
                             List.copyOf(revoked),
                             List.copyOf(audit),
                             List.copyOf(revokedHeld),
                             List.copyOf(cancels));
    }

    /// One revocation and the row state that caused it.
    public record Revocation(TicketId id, String rowState) {
        public static Revocation revocation(TicketId id, String rowState) {
            return new Revocation(id, rowState);
        }
    }

    /// `rows` are the rows the caller's transaction read (after the CAS of this poll's `accepted[]`); `runningOnEpoch` are the
    /// rows `RUNNING` on `(host, epoch)`. A reported id with no row in `rows` is in neither list.
    public static Statement stated(HostName host,
                                   long epoch,
                                   List<TicketId> accepted,
                                   List<TicketId> held,
                                   List<Ticket> rows,
                                   List<Ticket> runningOnEpoch) {
        var reported = Stream.concat(accepted.stream(), held.stream())
                             .distinct()
                             .toList();
        var reportedRows = reported.stream()
                                   .flatMap(id -> rowOf(id, rows).stream())
                                   .toList();
        var revokedRows = reportedRows.stream()
                                      .filter(row -> !row.isRunningOn(host, epoch))
                                      .toList();
        var runningRows = Stream.concat(reportedRows.stream()
                                                    .filter(row -> row.isRunningOn(host, epoch)),
                                        runningOnEpoch.stream()
                                                      .filter(row -> row.isRunningOn(host, epoch)))
                                .toList();
        return statement(ids(runningRows), ids(revokedRows), audit(revokedRows), revokedHeld(revokedRows, held), cancels(runningRows));
    }

    private static Option<Ticket> rowOf(TicketId id, List<Ticket> rows) {
        return Option.from(rows.stream()
                               .filter(row -> row.id()
                                                 .equals(id))
                               .findFirst());
    }

    private static List<TicketId> ids(List<Ticket> rows) {
        return rows.stream()
                   .map(Ticket::id)
                   .distinct()
                   .toList();
    }

    private static List<Revocation> audit(List<Ticket> revokedRows) {
        return revokedRows.stream()
                          .map(row -> Revocation.revocation(row.id(),
                                                            row.state()
                                                               .text()))
                          .toList();
    }

    private static List<TicketId> revokedHeld(List<Ticket> revokedRows, List<TicketId> held) {
        return ids(revokedRows).stream()
                               .filter(held::contains)
                               .toList();
    }

    private static List<TicketId> cancels(List<Ticket> runningRows) {
        return runningRows.stream()
                          .filter(Ticket::cancelRequested)
                          .map(Ticket::id)
                          .distinct()
                          .toList();
    }
}

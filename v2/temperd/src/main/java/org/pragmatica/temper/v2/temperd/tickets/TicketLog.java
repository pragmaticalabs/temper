package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.charset.StandardCharsets;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.Ticket;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.controller.TicketState.Offered;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.controller.TicketState.Sealed;
import org.pragmatica.temper.v2.controller.TicketState.Waiting;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.temperd.agents.ArchiveLog;
import org.pragmatica.temper.v2.temperd.rows.Archives;
import org.pragmatica.temper.v2.temperd.rows.Archives.Found.Absent;
import org.pragmatica.temper.v2.temperd.rows.Archives.Found.Expired;
import org.pragmatica.temper.v2.temperd.rows.Archives.Found.Present;
import org.pragmatica.temper.v2.temperd.rows.ControllerClock;
import org.pragmatica.temper.v2.temperd.rows.RowRead.Decoded;
import org.pragmatica.temper.v2.temperd.rows.RowRead.Unreadable;
import org.pragmatica.temper.v2.temperd.rows.RowRead;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.temper.v2.temperd.rows.TicketRows;
import org.pragmatica.temper.v2.temperd.rows.VerifiedRecord;
import org.pragmatica.temper.v2.temperd.rows.VerifiedRecord.ArchiveRef;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.LogServed;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.ReportsServed;
import org.pragmatica.temper.v2.temperd.tickets.TicketLogError.Fixed;
import org.pragmatica.temper.v2.temperd.tickets.TicketLogError.LogExpired;
import org.pragmatica.temper.v2.temperd.tickets.TicketLogError.NoRecord;
import org.pragmatica.temper.v2.temperd.tickets.TicketLogError.NotIngested;
import org.pragmatica.temper.v2.temperd.tickets.TicketLogError.RecordChainBroken;


/// The answer table of the log route (delta-log-laneclose 1.3, Invariant G): the answer is a total function of the ticket's state and the
/// chain. The state is an exhaustive switch over the sealed ticket-state type, so a new state does not compile; the `INGESTED` arm reads
/// the record through [VerifiedRecord] (hash recompute) and the archive through [Archives#read] (the one reader of the archive, keyed by the ticket id), then
/// recomputes the archive's SHA-256 against the record's `archive.sha256` before it parses the `log` member. The state is read with the
/// lazy lapses applied, as the ticket GET reads it, so a lapsed `WAITING` ticket answers `no-record(EXPIRED)` on both routes.
/// MARKED GUESS (G1): a broken chain answers `500` only; no alarm is raised on a read.
public sealed interface TicketLog {
    String BY_ID = TicketRows.SELECT_ROWS + " WHERE t.id = ?";
    String SEALED_ON_HOST = "SELECT sealed_hash IS NOT NULL AS sealed FROM tickets WHERE id = ?";
    String NO_RECORD_ROW = "no-records-row";
    String NO_ARCHIVE_FIELD = "no-archive-field";

    /// Rows 1-4h: the `log` of ticket `id`, or the answer of the table that names why there is none.
    static Promise<LogServed> read(SqlConnector connector, TicketId id) {
        return archived(connector, id).flatMap(bytes -> logOf(bytes).async());
    }

    /// The `reports.xml` of ticket `id` (#583): the same table, since the reports lie in the same archive as the log.
    static Promise<ReportsServed> reports(SqlConnector connector, TicketId id) {
        return archived(connector, id).flatMap(bytes -> reportsOf(bytes).async());
    }

    /// The archive of ticket `id`, its bytes checked against the record, or the answer of the table that names why there is none.
    private static Promise<byte[]> archived(SqlConnector connector, TicketId id) {
        return connector.queryOptional(BY_ID,
                                       RowRead.reading(TicketRows::ticket),
                                       id.text())
                        .flatMap(found -> found.fold(() -> unticketed(connector, id),
                                                     read -> shown(connector, id, read)));
    }

    private static Promise<byte[]> shown(SqlConnector connector, TicketId id, RowRead<Ticket> read) {
        return switch (read) {
            case Decoded<Ticket>(var ticket) -> answered(connector, ticket);
            case Unreadable<Ticket>(var row) -> byColumn(connector, id, row.state());
        };
    }

    /// A row this release cannot decode (#556): the table by its `state` column alone, with no lazy lapse applied. An `INGESTED`
    /// log needs only the record chain.
    private static Promise<byte[]> byColumn(SqlConnector connector, TicketId id, String state) {
        return switch (state) {
            case StateCodec.WAITING, StateCodec.OFFERED -> NotIngested.notIngested(state).<byte[]> promise();
            case StateCodec.RUNNING -> onHost(connector, id);
            case StateCodec.INGESTED -> ingested(connector, id);
            default -> NoRecord.noRecord(state).<byte[]> promise();
        };
    }

    /// Rows 1 and 2: a refusal is a sealed ticket in its own table (no record), anything else has no ticket.
    private static Promise<byte[]> unticketed(SqlConnector connector, TicketId id) {
        return Refusals.served(connector, id).flatMap(found -> found.fold(() -> Fixed.UNKNOWN_TICKET.<byte[]> promise(),
                                                                          served -> refusedNoRecord(served)));
    }

    private static Promise<byte[]> refusedNoRecord(Tickets.TicketServed served) {
        return NoRecord.noRecord(served.verdict().map(Verdict::text).or(StateCodec.SEALED)).<byte[]> promise();
    }

    private static Promise<byte[]> answered(SqlConnector connector, Ticket ticket) {
        return ControllerClock.read()
                              .async()
                              .flatMap(clock -> byState(connector,
                                                        ticket.viewed(clock)));
    }

    private static Promise<byte[]> byState(SqlConnector connector, Ticket ticket) {
        return switch (ticket.state()) {
            case Waiting _, Offered _ -> NotIngested.notIngested(StateCodec.name(ticket.state())).<byte[]> promise();
            case Running _ -> onHost(connector, ticket.id());
            case Sealed sealed -> NoRecord.noRecord(sealed.verdict().text()).<byte[]> promise();
            case Ingested _ -> ingested(connector, ticket.id());
        };
    }

    /// Row 3: `SEALED` on host is the agent's statement (`tickets.sealed_hash` set) while the state is still `RUNNING`.
    private static Promise<byte[]> onHost(SqlConnector connector, TicketId id) {
        return connector.queryOptional(SEALED_ON_HOST,
                                       row -> row.getBoolean("sealed"),
                                       id.text())
                        .flatMap(sealed -> NotIngested.notIngested(sealed.or(false)
                                                                   ? StateCodec.SEALED
                                                                   : StateCodec.RUNNING).<byte[]> promise());
    }

    /// Row 4a: the record verified against both hashes, or the broken chain with the failed check as the reason.
    private static Promise<byte[]> ingested(SqlConnector connector, TicketId id) {
        return connector.queryOptional(ArchiveLog.CHAIN_SQL,
                                       TicketLog::chained,
                                       id.text())
                        .flatMap(found -> found.fold(() -> RecordChainBroken.recordChainBroken(NO_RECORD_ROW).<byte[]> promise(),
                                                     verified -> named(connector, id, verified)));
    }

    private static Result<VerifiedRecord> chained(RowAccessor row) {
        return ArchiveLog.chain(row).mapError(cause -> RecordChainBroken.recordChainBroken(cause.message()));
    }

    private static Promise<byte[]> named(SqlConnector connector, TicketId id, VerifiedRecord verified) {
        return verified.archive()
                       .fold(() -> RecordChainBroken.recordChainBroken(NO_ARCHIVE_FIELD).<byte[]> promise(),
                             ref -> stored(connector, id, ref));
    }

    /// Rows 4c and 4d: the archive row, or why there is none (retention expired it, or the row is gone).
    private static Promise<byte[]> stored(SqlConnector connector, TicketId id, ArchiveRef ref) {
        return Archives.read(connector,
                             id.text())
                       .flatMap(found -> served(found, ref));
    }

    private static Promise<byte[]> served(Archives.Found found, ArchiveRef ref) {
        return switch (found) {
            case Absent _ -> Fixed.ARCHIVE_MISSING.<byte[]> promise();
            case Expired expired -> LogExpired.logExpired(expired.expiredAt()).<byte[]> promise();
            case Present present -> checked(present.bytes(), ref).async();
        };
    }

    /// Row 4e: the SHA-256 of the stored bytes is the record's `archive.sha256`, else the archive is not the one the record names.
    private static Result<byte[]> checked(byte[] bytes, ArchiveRef ref) {
        return ArchiveLog.digest(bytes).flatMap(actual -> actual.equals(ref.sha256())
                                                          ? Result.success(bytes)
                                                          : Fixed.ARCHIVE_CORRUPT.<byte[]> result());
    }

    /// Rows 4f and 4h: the `log` member of a named, matching archive; the ingest checks of the member answer as a broken chain.
    private static Result<LogServed> logOf(byte[] bytes) {
        return ArchiveLog.member(bytes)
                         .mapError(cause -> RecordChainBroken.recordChainBroken(cause.message()))
                         .map(log -> LogServed.logServed(new String(log, StandardCharsets.UTF_8)));
    }

    private static Result<ReportsServed> reportsOf(byte[] bytes) {
        return ArchiveLog.reports(bytes)
                         .mapError(cause -> RecordChainBroken.recordChainBroken(cause.message()))
                         .map(reports -> ReportsServed.reportsServed(new String(reports, StandardCharsets.UTF_8)));
    }

    record unused() implements TicketLog {}
}

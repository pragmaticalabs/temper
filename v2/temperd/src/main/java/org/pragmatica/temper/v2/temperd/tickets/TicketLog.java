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
        return connector.queryOptional(BY_ID,
                                       RowRead.reading(TicketRows::ticket),
                                       id.text())
                        .flatMap(found -> found.fold(() -> unticketed(connector, id),
                                                     read -> shown(connector, id, read)));
    }

    private static Promise<LogServed> shown(SqlConnector connector, TicketId id, RowRead<Ticket> read) {
        return switch (read) {
            case Decoded<Ticket>(var ticket) -> answered(connector, ticket);
            case Unreadable<Ticket>(var row) -> byColumn(connector, id, row.state());
        };
    }

    /// A row this release cannot decode (#556): the table by its `state` column alone, with no lazy lapse applied. An `INGESTED`
    /// log needs only the record chain.
    private static Promise<LogServed> byColumn(SqlConnector connector, TicketId id, String state) {
        return switch (state) {
            case StateCodec.WAITING, StateCodec.OFFERED -> NotIngested.notIngested(state).<LogServed> promise();
            case StateCodec.RUNNING -> onHost(connector, id);
            case StateCodec.INGESTED -> ingested(connector, id);
            default -> NoRecord.noRecord(state).<LogServed> promise();
        };
    }

    /// Rows 1 and 2: a refusal is a sealed ticket in its own table (no record), anything else has no ticket.
    private static Promise<LogServed> unticketed(SqlConnector connector, TicketId id) {
        return Refusals.served(connector, id).flatMap(found -> found.fold(() -> Fixed.UNKNOWN_TICKET.<LogServed> promise(),
                                                                          served -> refusedNoRecord(served)));
    }

    private static Promise<LogServed> refusedNoRecord(Tickets.TicketServed served) {
        return NoRecord.noRecord(served.verdict().map(Verdict::text).or(StateCodec.SEALED)).<LogServed> promise();
    }

    private static Promise<LogServed> answered(SqlConnector connector, Ticket ticket) {
        return ControllerClock.read()
                              .async()
                              .flatMap(clock -> byState(connector,
                                                        ticket.viewed(clock)));
    }

    private static Promise<LogServed> byState(SqlConnector connector, Ticket ticket) {
        return switch (ticket.state()) {
            case Waiting _, Offered _ -> NotIngested.notIngested(StateCodec.name(ticket.state())).<LogServed> promise();
            case Running _ -> onHost(connector, ticket.id());
            case Sealed sealed -> NoRecord.noRecord(sealed.verdict().text()).<LogServed> promise();
            case Ingested _ -> ingested(connector, ticket.id());
        };
    }

    /// Row 3: `SEALED` on host is the agent's statement (`tickets.sealed_hash` set) while the state is still `RUNNING`.
    private static Promise<LogServed> onHost(SqlConnector connector, TicketId id) {
        return connector.queryOptional(SEALED_ON_HOST,
                                       row -> row.getBoolean("sealed"),
                                       id.text())
                        .flatMap(sealed -> NotIngested.notIngested(sealed.or(false)
                                                                   ? StateCodec.SEALED
                                                                   : StateCodec.RUNNING).<LogServed> promise());
    }

    /// Row 4a: the record verified against both hashes, or the broken chain with the failed check as the reason.
    private static Promise<LogServed> ingested(SqlConnector connector, TicketId id) {
        return connector.queryOptional(ArchiveLog.CHAIN_SQL,
                                       TicketLog::chained,
                                       id.text())
                        .flatMap(found -> found.fold(() -> RecordChainBroken.recordChainBroken(NO_RECORD_ROW).<LogServed> promise(),
                                                     verified -> named(connector, id, verified)));
    }

    private static Result<VerifiedRecord> chained(RowAccessor row) {
        return ArchiveLog.chain(row).mapError(cause -> RecordChainBroken.recordChainBroken(cause.message()));
    }

    private static Promise<LogServed> named(SqlConnector connector, TicketId id, VerifiedRecord verified) {
        return verified.archive()
                       .fold(() -> RecordChainBroken.recordChainBroken(NO_ARCHIVE_FIELD).<LogServed> promise(),
                             ref -> stored(connector, id, ref));
    }

    /// Rows 4c and 4d: the archive row, or why there is none (retention expired it, or the row is gone).
    private static Promise<LogServed> stored(SqlConnector connector, TicketId id, ArchiveRef ref) {
        return Archives.read(connector,
                             id.text())
                       .flatMap(found -> served(found, ref));
    }

    private static Promise<LogServed> served(Archives.Found found, ArchiveRef ref) {
        return switch (found) {
            case Absent _ -> Fixed.ARCHIVE_MISSING.<LogServed> promise();
            case Expired expired -> LogExpired.logExpired(expired.expiredAt()).<LogServed> promise();
            case Present present -> checked(present.bytes(), ref).async();
        };
    }

    /// Row 4e: the SHA-256 of the stored bytes is the record's `archive.sha256`, else the archive is not the one the record names.
    private static Result<LogServed> checked(byte[] bytes, ArchiveRef ref) {
        return ArchiveLog.digest(bytes).flatMap(actual -> actual.equals(ref.sha256())
                                                          ? logOf(bytes)
                                                          : Fixed.ARCHIVE_CORRUPT.<LogServed> result());
    }

    /// Rows 4f and 4h: the `log` member of a named, matching archive; the ingest checks of the member answer as a broken chain.
    private static Result<LogServed> logOf(byte[] bytes) {
        return ArchiveLog.member(bytes)
                         .mapError(cause -> RecordChainBroken.recordChainBroken(cause.message()))
                         .map(log -> LogServed.logServed(new String(log, StandardCharsets.UTF_8)));
    }

    record unused() implements TicketLog {}
}

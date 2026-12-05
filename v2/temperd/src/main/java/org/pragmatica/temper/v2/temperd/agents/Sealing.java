package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

import org.pragmatica.aether.resource.db.RowMapper.RowAccessor;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// RP-B, the statements the agent makes about the records it sealed, and what the controller answers to them (design IB4, 5.1;
/// delta-log-laneclose 1.1). `sealed[{id,hash}]` of a poll is H: the poll writes it to `tickets.sealed_hash` ONCE, and only for the
/// lease holder (the ticket `RUNNING` on that host and epoch). A later statement of a different H' raises the alarm
/// `sealed-hash-conflict(<id>)` and writes nothing else; this class is the only writer of the column. `PUT records` is stored only
/// when its record hashes to H ([RecordTransaction]). `acks[]` of the answer lists the stated ids whose stored record has the stated
/// hash and the ticket's `sealed_hash`: the `records` row exists only once the upload committed (INGESTED), so an id is never acked
/// before it is stored.
sealed interface Sealing {
    String SEAL = "UPDATE tickets SET sealed_hash = ? WHERE id = ? AND sealed_hash IS NULL AND state = 'RUNNING'"
                + " AND state_detail->>'host' = ? AND (state_detail->>'epoch')::bigint = ?";

    String CONFLICT = "INSERT INTO sealed_hash_conflicts(id, host, epoch, hash, seen_at) SELECT id, ?, ?, ?, now() FROM tickets"
                    + " WHERE id = ? AND sealed_hash IS NOT NULL AND sealed_hash <> ?"
                    + " ON CONFLICT (id) DO UPDATE SET host = EXCLUDED.host, epoch = EXCLUDED.epoch, hash = EXCLUDED.hash,"
                    + " seen_at = EXCLUDED.seen_at";

    String STATED = "SELECT sealed_hash FROM tickets WHERE id = ? AND sealed_hash IS NOT NULL";

    String STORED = "SELECT r.id, r.hash FROM records r JOIN tickets t ON t.id = r.id"
                  + " WHERE r.id = ANY (string_to_array(?, ',')) AND t.sealed_hash = r.hash";

    String REFUSE = "INSERT INTO upload_refusals(id, host, epoch, hash, reason, refused_at) VALUES (?, ?, ?, ?, ?, now())"
                  + " ON CONFLICT (id) DO UPDATE SET host = EXCLUDED.host, epoch = EXCLUDED.epoch, hash = EXCLUDED.hash,"
                  + " reason = EXCLUDED.reason, refused_at = EXCLUDED.refused_at";

    /// One stored record: its ticket and the hash it was stored with.
    record Held(TicketId id, String hash) {
        static Held held(TicketId id, String hash) {
            return new Held(id, hash);
        }

        static Result<Held> stored(RowAccessor row) {
            return Result.all(row.getString("id").flatMap(TicketId::ticketId),
                              row.getString("hash"))
                         .map(Held::held);
        }
    }

    /// Writes the poll's statements (H once, a conflict as an alarm) and answers the ids to ack.
    static Promise<List<TicketId>> stated(SqlConnector tx, HostName host, PollBody poll) {
        return tx.batch(SEAL,
                        seals(host, poll))
                 .flatMap(_ -> tx.batch(CONFLICT,
                                        conflicts(host, poll)))
                 .flatMap(_ -> acked(tx, poll));
    }

    /// H, the hash the poll stated for the ticket, none when no statement was written.
    static Promise<Option<String>> statement(SqlConnector tx, TicketId id) {
        return tx.queryOptional(STATED, row -> row.getString("sealed_hash"), id.value());
    }

    /// Records that an upload was refused (opens `upload-refused(<id>)` until a record of the ticket is stored).
    static Promise<Integer> refused(SqlConnector tx,
                                    HostName host,
                                    long epoch,
                                    TicketId id,
                                    String hash,
                                    String reason) {
        return tx.update(REFUSE, id.value(), host.text(), epoch, hash, reason);
    }

    private static List<Object[]> seals(HostName host, PollBody poll) {
        return poll.sealed()
                   .stream()
                   .map(sealed -> new Object[]{sealed.hash(), sealed.id()
                                                                    .value(), host.text(), poll.epoch()})
                   .toList();
    }

    private static List<Object[]> conflicts(HostName host, PollBody poll) {
        return poll.sealed()
                   .stream()
                   .map(sealed -> new Object[]{host.text(), poll.epoch(), sealed.hash(), sealed.id()
                                                                                               .value(), sealed.hash()})
                   .toList();
    }

    private static Promise<List<TicketId>> acked(SqlConnector tx, PollBody poll) {
        return poll.sealed()
                   .isEmpty()
               ? Promise.success(List.of())
               : tx.queryList(STORED,
                              Held::stored,
                              stated(poll))
                   .map(held -> acks(poll, held));
    }

    private static String stated(PollBody poll) {
        return String.join(",",
                           poll.sealed().stream().map(sealed -> sealed.id()
                                                                      .value()).toList());
    }

    private static List<TicketId> acks(PollBody poll, List<Held> held) {
        return poll.sealed()
                   .stream()
                   .filter(sealed -> held.contains(Held.held(sealed.id(),
                                                             sealed.hash())))
                   .map(PollBody.Sealed::id)
                   .toList();
    }

    record unused() implements Sealing {}
}

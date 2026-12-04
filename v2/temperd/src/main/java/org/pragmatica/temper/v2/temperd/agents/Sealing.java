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


/// RP-B, the statements the agent makes about the records it sealed, and what the controller answers to them (design IB4, 5.1).
/// `sealed[{id,hash}]` of a poll is kept per (ticket, host, epoch), the FIRST hash staying (MARKED GUESS: the agent never re-seals a
/// record, so a second hash for one key is not a correction); `PUT records` is stored only when its record hashes to the stated hash
/// ([RecordTransaction]). `acks[]` of the answer lists the ids the poll states whose stored record has the stated hash: the `records`
/// row exists only once the upload committed (INGESTED), so an id is never acked before it is stored, and the hash covers the host
/// and the epoch of the record, so the stored record is the one that host's epoch uploaded.
sealed interface Sealing {
    String INSERT = "INSERT INTO sealed_statements(id, host, epoch, hash) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING";
    String STATED = "SELECT hash FROM sealed_statements WHERE id = ? AND host = ? AND epoch = ?";
    String STORED = "SELECT id, hash FROM records WHERE id = ANY (string_to_array(?, ','))";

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

    /// Keeps the poll's statements and answers the ids to ack: the stated ids whose stored record has the stated hash.
    static Promise<List<TicketId>> stated(SqlConnector tx, HostName host, PollBody poll) {
        return tx.batch(INSERT,
                        statements(host, poll))
                 .flatMap(_ -> acked(tx, poll));
    }

    /// The hash the host stated for the ticket on that epoch, none when it stated nothing.
    static Promise<Option<String>> statement(SqlConnector tx, HostName host, long epoch, TicketId id) {
        return tx.queryOptional(STATED, row -> row.getString("hash"), id.value(), host.text(), epoch);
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

    private static List<Object[]> statements(HostName host, PollBody poll) {
        return poll.sealed()
                   .stream()
                   .map(sealed -> new Object[]{sealed.id()
                                                     .value(), host.text(), poll.epoch(), sealed.hash()})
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

package org.pragmatica.temper.v2.temperd.rows;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// Invariant R (delta-log-laneclose 1.2): every field a verdict, the record GET or `temper wait` reads comes from `records.raw`,
/// verified against `records.hash` and `tickets.sealed_hash`; `records.body` (JSONB) is an index and is never read for a value. This is
/// the one type that holds those fields, and its only way in is [#from]: it recomputes the SHA-256 of the bytes, compares it with
/// both hashes, and only then parses them. `archive` is the record's `archive {sha256, size}` field, read from the same verified bytes.
public final class VerifiedRecord {
    private final byte[] raw;
    private final String hash;
    private final TicketRecord record;
    private final Option<ArchiveRef> archive;

    /// The record's `archive` field (delta-log-laneclose 1.1, written by the agent's seal before H is computed).
    public record ArchiveRef(String sha256, long size) {
        /// Only the archive field of a record's JSON, the protocol mapper ignoring every other member.
        private record Field(Option<ArchiveRef> archive) {}

        /// The archive field of `text`, none when the record has none. Ingest reads it from bytes whose hash it has just compared with H;
        /// a reader of a stored record gets it from [VerifiedRecord#archive].
        public static Result<Option<ArchiveRef>> in(String text) {
            return ProtocolJson.mapper()
                               .readString(text, Field.class)
                               .map(Field::archive);
        }
    }

    private VerifiedRecord(byte[] raw, String hash, TicketRecord record, Option<ArchiveRef> archive) {
        this.raw = raw;
        this.hash = hash;
        this.record = record;
        this.archive = archive;
    }

    private static VerifiedRecord assembled(byte[] raw, String hash, TicketRecord record, Option<ArchiveRef> archive) {
        return new VerifiedRecord(raw, hash, record, archive);
    }

    /// The bytes the hash covers.
    public byte[] raw() {
        return raw.clone();
    }

    /// The hash all three of `raw`, `records.hash` and `tickets.sealed_hash` agree on.
    public String hash() {
        return hash;
    }

    /// The parsed record, the one source of the verdict's facts.
    public TicketRecord record() {
        return record;
    }

    /// The `archive {sha256, size}` field, none when the record has none.
    public Option<ArchiveRef> archive() {
        return archive;
    }

    /// The text the hash covers, served byte for byte.
    public String text() {
        return new String(raw, StandardCharsets.UTF_8);
    }

    /// `raw` verified against `recordHash` (`records.hash`) and `sealedHash` (`tickets.sealed_hash`), then parsed. A mismatch of either
    /// is a broken chain: nothing of the bytes is parsed.
    public static Result<VerifiedRecord> from(byte[] raw, String recordHash, String sealedHash) {
        return digest(raw).flatMap(actual -> checked(raw, actual, recordHash, sealedHash));
    }

    private static Result<VerifiedRecord> checked(byte[] raw, String actual, String recordHash, String sealedHash) {
        return actual.equals(recordHash) && actual.equals(sealedHash)
               ? parsed(raw, actual)
               : Causes.cause("record-chain-broken: sha256(raw) " + actual
                             + " is not records.hash " + recordHash
                             + " and tickets.sealed_hash " + sealedHash).result();
    }

    private static Result<VerifiedRecord> parsed(byte[] raw, String hash) {
        var text = new String(raw, StandardCharsets.UTF_8);

        return Result.all(ProtocolJson.mapper().readString(text, TicketRecord.class),
                          ArchiveRef.in(text))
                     .map((record, archive) -> assembled(raw, hash, record, archive));
    }

    private static Result<String> digest(byte[] raw) {
        return Result.lift(Causes::fromThrowable,
                           () -> MessageDigest.getInstance("SHA-256"))
                     .map(md -> HexFormat.of().formatHex(md.digest(raw)));
    }
}

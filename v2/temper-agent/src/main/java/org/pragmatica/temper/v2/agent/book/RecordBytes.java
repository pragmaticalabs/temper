package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.protocol.check.Components;


/// The one serialisation of a sealed record: the exact bytes that are written to `record.json` and the sha-256 (lower-case hex)
/// of those same bytes. They are made together, once, by a `RecordCodec`; nothing downstream serialises the record again, so the
/// hash the poll reports (`sealed[{id,hash}]`) is the hash of the file on disk (IB4).
public record RecordBytes(byte[] bytes, String hash) {
    public RecordBytes(byte[] bytes, String hash) {
        this.bytes = bytes;
        this.hash = hash;
        Components.nonNull(this);
    }

    public static RecordBytes recordBytes(byte[] bytes, String hash) {
        return new RecordBytes(bytes, hash);
    }
}

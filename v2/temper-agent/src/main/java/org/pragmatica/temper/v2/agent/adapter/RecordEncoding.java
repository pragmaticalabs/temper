package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// The record's one serialisation: the wire mapper's JSON, as UTF-8 bytes, and the sha-256 of those same bytes. The bytes are made
/// once; the hash is taken from them and the writer writes them, so no second serialisation can separate the hash from the file.
public sealed interface RecordEncoding {
    static RecordCodec jsonCodec() {
        return RecordEncoding::encode;
    }

    private static Result<RecordBytes> encode(TicketRecord record) {
        return BookStores.MAPPER.writeAsString(record)
                                .map(text -> text.getBytes(StandardCharsets.UTF_8))
                                .flatMap(RecordEncoding::hashed);
    }

    private static Result<RecordBytes> hashed(byte[] bytes) {
        return RecordDigest.sha256(bytes).map(hash -> RecordBytes.recordBytes(bytes, hash));
    }

    record unused() implements RecordEncoding {}
}

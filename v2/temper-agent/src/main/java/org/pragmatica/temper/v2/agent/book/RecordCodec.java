package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// The record's one way to bytes: serialises it once and hashes those bytes (`RecordBytes`). Production is JSON over the wire
/// mapper and SHA-256 (`RecordEncoding`); a test counts the calls, so a second serialisation between the hash and the write is
/// visible.
public interface RecordCodec {
    Result<RecordBytes> encode(TicketRecord record);
}

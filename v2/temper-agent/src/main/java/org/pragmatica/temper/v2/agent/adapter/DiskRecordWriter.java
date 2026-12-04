package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.unit.UnitError;


/// STUB: red-first.
public sealed interface DiskRecordWriter {
    /// Makes the file durable: its bytes are on the disk when this returns.
    interface Sync {
        Result<Unit> sync(Path file);
    }

    /// Puts the synced sibling on the record's name.
    interface Publish {
        Result<Unit> publish(Path from, Path to);
    }

    static RecordWriter diskRecordWriter(Path tickets) {
        return diskRecordWriter(tickets,
                                file -> UnitError.Unknown.unknown("stub").result(),
                                (from, to) -> UnitError.Unknown.unknown("stub").result());
    }

    static RecordWriter diskRecordWriter(Path tickets, Sync sync, Publish publish) {
        return (id, bytes) -> UnitError.Unknown.unknown("stub").result();
    }

    record unused() implements DiskRecordWriter {}
}

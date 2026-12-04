package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.agent.unit.UnitError;


/// STUB: red-first.
public sealed interface RecordEncoding {
    static RecordCodec jsonCodec() {
        return record -> UnitError.Unknown.unknown("stub").result();
    }

    record unused() implements RecordEncoding {}
}

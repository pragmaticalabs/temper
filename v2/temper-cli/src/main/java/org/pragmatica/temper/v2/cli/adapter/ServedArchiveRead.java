package org.pragmatica.temper.v2.cli.adapter;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.ServedArchive;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;


/// The part of a served ticket the report verbs read; every other member is ignored.
record ServedArchiveRead(String id, Option<String> original, Option<Beside> record) {
    static ServedArchiveRead servedArchiveRead(String id, Option<String> original, Option<Beside> record) {
        return new ServedArchiveRead(id, original, record);
    }

    record Beside(Option<ArchiveRef> archive) {
        static Beside beside(Option<ArchiveRef> archive) {
            return new Beside(archive);
        }
    }

    static Result<ServedArchive> servedArchive(String body) {
        return ProtocolJson.mapper()
                           .readString(body, ServedArchiveRead.class)
                           .mapError(cause -> ReadFailure.Protocol.protocol("ticket body",
                                                                            cause.message()))
                           .flatMap(ServedArchiveRead::identified);
    }

    private static Result<ServedArchive> identified(ServedArchiveRead read) {
        return Option.option(read.id())
                     .toResult(ReadFailure.Protocol.protocol("ticket body", "no ticket id"))
                     .map(id -> ServedArchive.servedArchive(id,
                                                            read.original(),
                                                            read.record().flatMap(Beside::archive)));
    }
}

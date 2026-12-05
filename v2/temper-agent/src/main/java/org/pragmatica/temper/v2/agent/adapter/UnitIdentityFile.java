package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// STUB (red commit): the real file lands with the fix.
public sealed interface UnitIdentityFile {
    static UnitIdentities unitIdentityFile(Path tickets) {
        return new UnitIdentities() {
            @Override
            public Result<Option<UnitIdentity>> find(TicketId id) {
                return success(Option.none());
            }

            @Override
            public Result<Unit> record(TicketId id, UnitIdentity identity) {
                return success(unit());
            }
        };
    }

    record unused() implements UnitIdentityFile {}
}

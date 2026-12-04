package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.record.Exit;


/// RED STUB (WP2 red-first): the exit rule of AD5 (D:798-808); every status is a failure until the code commit.
public sealed interface ExitTable {
    static Result<Exit> exit(UnitStatus status) {
        return UnitError.Unknown.unknown("exit table not implemented").result();
    }

    record unused() implements ExitTable {}
}

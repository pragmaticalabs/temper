package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

/// The result file of `temper wait`, written whole or not at all. STUB (red commit): writes nothing.
public sealed interface ResultFile {
    static Result<Unit> write(Path target, WaitResult result) {
        return ReadFailure.Protocol.protocol("not implemented").result();
    }

    record unused() implements ResultFile {}
}

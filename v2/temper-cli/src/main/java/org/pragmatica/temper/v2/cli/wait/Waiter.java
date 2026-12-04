package org.pragmatica.temper.v2.cli.wait;

import java.time.InstantSource;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

/// The wait engine: no process, no argv, no clock of its own. STUB (red commit): reads nothing and always fails.
public sealed interface Waiter {
    static Result<WaitResult> run(WaitSpec spec, InstantSource clock, Sleeper sleeper, ParentSource parents, Reads reads) {
        return ReadFailure.Protocol.protocol("not implemented").result();
    }

    record unused() implements Waiter {}
}

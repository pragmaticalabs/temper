package org.pragmatica.temper.v2.agent.adapter;

import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The minimal #314 slice (R-DRIFT-1): a drift read that fails stays fail-closed (`HostPollSource` offers `H=0` with `partition-drift`), and
/// its cause is written to the journal, one line per failed poll, so an operator reads why the host offers nothing. A read that works
/// writes nothing.
public record LoggedDrift(DriftSource source, Consumer<String> journal) implements DriftSource {
    public LoggedDrift(DriftSource source, Consumer<String> journal) {
        this.source = source;
        this.journal = journal;
        Components.nonNull(this);
    }

    public static LoggedDrift loggedDrift(DriftSource source, Consumer<String> journal) {
        return new LoggedDrift(source, journal);
    }

    @Override
    public Result<DriftReading> read() {
        return source.read()
                     .onFailure(cause -> journal.accept(line(cause)));
    }

    /// One journal line: the cause's lines joined.
    static String line(Cause cause) {
        return "temper-agent drift read failed: " + cause.message()
                                                         .replace('\n', ' ')
                                                         .replace('\r', ' ');
    }
}

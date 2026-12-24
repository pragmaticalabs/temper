package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The minimal #314 slice (R-DRIFT-1): a drift read that fails stays fail-closed (`HostPollSource` offers `H=0` with `partition-drift`), and
/// its cause is written to the journal, one line per failed poll, so an operator reads why the host offers nothing. A read that works
/// writes one line per difference it found (the field and both values), and one when they are gone, only when they are not those of the read before: a drift that
/// stays is not written again at every poll.
public record LoggedDrift(DriftSource source, Consumer<String> journal, AtomicReference<List<String>> last) implements DriftSource {
    public LoggedDrift(DriftSource source, Consumer<String> journal, AtomicReference<List<String>> last) {
        this.source = source;
        this.journal = journal;
        this.last = last;
        Components.nonNull(this);
    }

    public static LoggedDrift loggedDrift(DriftSource source, Consumer<String> journal) {
        return new LoggedDrift(source, journal, new AtomicReference<>(List.of()));
    }

    @Override
    public Result<DriftReading> read() {
        return source.read()
                     .onSuccess(reading -> found(reading.differences()))
                     .onFailure(cause -> journal.accept(line(cause)));
    }

    private void found(List<String> differences) {
        if (last.getAndSet(differences).equals(differences)) {
            return;
        }

        lines(differences).forEach(journal);
    }

    private static List<String> lines(List<String> differences) {
        return differences.isEmpty()
               ? List.of("temper-agent drift: none any more")
               : differences.stream()
                            .map(difference -> flat("temper-agent drift: " + difference))
                            .toList();
    }

    /// One journal line: the cause's lines joined.
    static String line(Cause cause) {
        return flat("temper-agent drift read failed: " + cause.message());
    }

    private static String flat(String text) {
        return text.replace('\n', ' ')
                   .replace('\r', ' ');
    }
}

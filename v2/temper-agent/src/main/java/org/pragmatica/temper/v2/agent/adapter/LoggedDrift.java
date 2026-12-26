package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A drift read that fails stays fail-closed (`HostPollSource` offers `H=0` with `partition-drift`). The journal gets what an operator needs
/// to read why: one line per difference found (the field and both values), or one line with the cause of a failed read, and one line when
/// there is nothing left to say. Lines are written only when the set of texts is not that of the read before, so what stays is not written
/// again at every poll.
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
                     .onSuccess(reading -> found(differenceLines(reading)))
                     .onFailure(cause -> found(List.of(line(cause))));
    }

    private void found(List<String> texts) {
        var set = texts.stream()
                       .sorted()
                       .toList();

        if (last.getAndSet(set).equals(set)) {
            return;
        }

        if (texts.isEmpty()) {
            journal.accept("temper-agent drift: none any more");
        }

        texts.forEach(journal);
    }

    private static List<String> differenceLines(DriftReading reading) {
        return reading.differences()
                      .stream()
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

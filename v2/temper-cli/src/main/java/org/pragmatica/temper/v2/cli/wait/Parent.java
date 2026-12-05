package org.pragmatica.temper.v2.cli.wait;

import java.time.Instant;


/// The process that started the wait, as the wait can recognise it again: the pid alone is reused by the OS, the pair is not
/// (D:1397, the pid-reuse case).
public record Parent(long pid, Instant startedAt) {
    public static Parent parent(long pid, Instant startedAt) {
        return new Parent(pid, startedAt);
    }
}

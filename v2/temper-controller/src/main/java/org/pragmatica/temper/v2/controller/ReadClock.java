package org.pragmatica.temper.v2.controller;

import java.time.Duration;

import org.pragmatica.temper.v2.protocol.time.UtcInstant;

/// The two times every derived state is read against (IB5, AD8): `startedAt`, the start of the running `temperd` process, and
/// `now`, the time of the read. Nothing here is stored: each poll and each read builds its own.
public record ReadClock(UtcInstant startedAt, UtcInstant now) {
    public static ReadClock readClock(UtcInstant startedAt, UtcInstant now) {
        return new ReadClock(startedAt, now);
    }

    /// True when more than `span` has passed since `since`: "within `span`" includes its bound, so the derived state flips only
    /// after it (MARKED GUESS: the design says "within T" and "older than K" and names no tie rule).
    public boolean pastBy(UtcInstant since, Duration span) {
        return now.value()
                  .isAfter(since.value()
                                .plus(span));
    }

    public boolean past(UtcInstant deadline) {
        return now.value()
                  .isAfter(deadline.value());
    }
}

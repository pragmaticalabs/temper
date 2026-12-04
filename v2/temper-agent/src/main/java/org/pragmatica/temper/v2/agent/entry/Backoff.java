package org.pragmatica.temper.v2.agent.entry;

import java.time.Duration;


/// The wait between polls: every 5 s while polls succeed; after failures, 5-60 s with jitter (design 5.1). MARKED GUESS: the
/// curve (doubling from 5 s, the jitter adding up to half again) is not in the design; the 5 s floor and the 60 s ceiling are.
public sealed interface Backoff {
    long PERIOD_MILLIS = 5_000;
    long CEILING_MILLIS = 60_000;
    int MAX_DOUBLINGS = 10;

    static Duration afterSuccess() {
        return Duration.ofMillis(PERIOD_MILLIS);
    }

    /// The wait for a failure no retry mends (a rejected key): the ceiling at once, with no jitter above it.
    static Duration atCeiling() {
        return Duration.ofMillis(CEILING_MILLIS);
    }

    /// `jitter` is a draw in `[0, 1)`; `failures` is the number of failed polls in a row, at least 1.
    static Duration afterFailures(int failures, double jitter) {
        return Duration.ofMillis(Math.min(CEILING_MILLIS, Math.round(doubled(failures) * (1 + jitter / 2))));
    }

    private static long doubled(int failures) {
        return Math.min(CEILING_MILLIS,
                        PERIOD_MILLIS<< Math.min(MAX_DOUBLINGS, Math.max(0, failures - 1)));
    }

    record unused() implements Backoff {}
}

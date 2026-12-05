package org.pragmatica.temper.v2.temperd.rows;

import java.time.Instant;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ReadClock;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// IB5's two times for every slice: `controller_started_at`, the start of the running `temperd` process (design 3.2), and the
/// time of the read. One source, so the slices cannot disagree about when the controller started: a restart longer than `T`
/// leaves every host not silent for `T` after the boot, whatever route reads it.
/// MARKED GUESSES: the start is the OS start time of the process, falling back to the load time of this class where the platform
/// does not report one; the system property `temperd.started-at` (an RFC 3339 UTC instant) replaces it, so a test can place the
/// controller's start without waiting `T`, and a value that is not an instant is ignored.
public sealed interface ControllerClock {
    String STARTED_AT_PROPERTY = "temperd.started-at";
    Instant BOOT = ProcessHandle.current().info().startInstant().orElseGet(Instant::now);

    /// The clock of one read, built now.
    static Result<ReadClock> read() {
        return Result.all(UtcInstant.utcInstant(startedAt()),
                          UtcInstant.utcInstant(Instant.now()))
                     .map(ReadClock::readClock);
    }

    /// `controller_started_at`.
    static Instant startedAt() {
        return Option.option(System.getProperty(STARTED_AT_PROPERTY))
                     .flatMap(text -> UtcInstant.utcInstant(text).option())
                     .map(UtcInstant::value)
                     .or(BOOT);
    }

    record unused() implements ControllerClock {}
}

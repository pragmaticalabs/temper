package org.pragmatica.temper.v2.agent.adapter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Unit;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Unit.unit;


/// How far the last answer lets this host's bookings pass `H`, in percent of `H` (O-1224); none: they end at `H`. Held in memory only and
/// replaced by every answer before its offers are judged, so an answer that states none ends overbooking and a restarted agent books up to
/// `H` until its first answer (the same discipline as `Unknowns`).
///
/// It also holds when this host last took a job: a job loads the host most while it starts, and no load figure shows a start that has just
/// begun, so the next job above `H` waits `PACE` after any other. A restart forgets it: the first job above `H` then does not wait.
///
/// The memory limit (`H_ctl_override`) is held the same way too: a bound of `H`, which the percent then counts from; none after a restart and when an answer states none.
///
/// The small slot's switch (temper#624) is held the same way: replaced by every answer, off after a restart and when an answer states none.
public final class Overbooking {
    static final Duration PACE = Duration.ofMinutes(2);

    private final AtomicReference<Option<Integer>> stated = new AtomicReference<>(none());
    private final AtomicReference<Option<Instant>> accepted = new AtomicReference<>(none());
    private final AtomicReference<Boolean> slotOn = new AtomicReference<>(false);
    private final AtomicReference<Option<Long>> limit = new AtomicReference<>(none());
    private final Clock clock;

    private Overbooking(Clock clock) {
        this.clock = clock;
    }

    public static Overbooking overbooking(Clock clock) {
        return new Overbooking(clock);
    }

    public Unit replace(Option<Integer> percent) {
        stated.set(percent);

        return unit();
    }

    public Option<Integer> percent() {
        return stated.get();
    }

    public Unit smallSlot(Option<Boolean> stated) {
        slotOn.set(stated.or(false));

        return unit();
    }

    public boolean slotOn() {
        return slotOn.get();
    }

    public Unit limit(Option<Long> stated) {
        limit.set(stated);

        return unit();
    }

    public Option<Long> limit() {
        return limit.get();
    }

    /// `h`, or the limit when that is less.
    public long limited(long h) {
        return limit.get()
                    .map(most -> Math.min(h, most))
                    .or(h);
    }

    /// A job was taken now, below or above `H`.
    public Unit accepted() {
        accepted.set(some(clock.instant()));

        return unit();
    }

    /// Less than `PACE` ago a job was taken. A clock set back does not hold the host closed: a time ahead of now is no pace.
    public boolean paced() {
        var now = clock.instant();

        return accepted.get()
                       .filter(at -> !at.isAfter(now) && now.isBefore(at.plus(PACE)))
                       .isPresent();
    }
}

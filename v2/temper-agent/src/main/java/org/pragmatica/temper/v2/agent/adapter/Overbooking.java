package org.pragmatica.temper.v2.agent.adapter;

import java.util.concurrent.atomic.AtomicReference;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Unit;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Unit.unit;


/// How far the last answer lets this host's bookings pass `H`, in percent of `H` (O-1224); none: they end at `H`. Held in memory only and
/// replaced by every answer before its offers are judged, so an answer that states none ends overbooking and a restarted agent books up to
/// `H` until its first answer (the same discipline as `Unknowns`).
public final class Overbooking {
    private final AtomicReference<Option<Integer>> stated = new AtomicReference<>(none());

    private Overbooking() {}

    public static Overbooking overbooking() {
        return new Overbooking();
    }

    public Unit replace(Option<Integer> percent) {
        stated.set(percent);

        return unit();
    }

    public Option<Integer> percent() {
        return stated.get();
    }
}

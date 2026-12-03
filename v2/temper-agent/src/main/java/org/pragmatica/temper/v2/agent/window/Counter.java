package org.pragmatica.temper.v2.agent.window;

/// The one arithmetic of the window: a counter's change between the baseline and the end. The counters are monotone since boot
/// (D845); a counter that is below its baseline belongs to a cgroup that was removed and created again (a restarted unit, a
/// new slice), whose counters begin at zero, so everything it counts happened after the baseline and the delta is the end value
/// (marked guess, facts G-a: the design states monotone counters, not the recreated cgroup).
public sealed interface Counter {
    static long since(long baseline, long end) {
        return end >= baseline
               ? end - baseline
               : end;
    }

    record unused() implements Counter {}
}

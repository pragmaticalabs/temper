package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Unit;

import static org.pragmatica.lang.Unit.unit;


/// A named hook at an IB1 step. The default hook does nothing; the selected one hands its point to the halter, which in
/// production is a kill-equivalent exit. The loop asks at every point, so a test or the kill matrix chooses by selecting, not by
/// patching code.
public interface FaultHook {
    Unit reached(FaultPoint point);

    /// The point passes the value through, so a hook sits inside a chain without a statement of its own.
    default <T> T at(FaultPoint point, T value) {
        reached(point);

        return value;
    }

    static FaultHook none() {
        return point -> unit();
    }

    static FaultHook selected(FaultPoint chosen, Fn1<Unit, FaultPoint> halter) {
        return point -> point == chosen
                        ? halter.apply(point)
                        : unit();
    }
}

package org.pragmatica.temper.v2.agent.window;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;


/// The one arithmetic of the window: a counter's change between the baseline and the end. The counters are monotone since boot
/// (D845), so `end >= baseline` and the delta is their difference. Anything else is a typed failure, never a verdict (CTO
/// invariant, C-V2-TIERS F1): a negative baseline is refused by the records that hold it, and an end below its baseline is a
/// counter that went backwards, which no window may read as a delta. The one reset the window knows, a restarted docker unit
/// whose cgroup begins again at zero, is decided by `DockerMark`, not here.
public sealed interface Counter {
    Fn1<Cause, String> BACKWARDS = Causes.forOneValue("A window counter is negative or went backwards: %s");

    static Result<Long> since(long baseline, long end) {
        return Verify.ensure(baseline,
                             Verify.Is::nonNegative,
                             BACKWARDS.apply("baseline " + baseline))
                     .flatMap(_ -> Verify.ensure(end,
                                                 Verify.Is::greaterThanOrEqualTo,
                                                 baseline,
                                                 BACKWARDS.apply("end " + end + " is below its baseline " + baseline)))
                     .map(_ -> end - baseline);
    }

    record unused() implements Counter {}
}

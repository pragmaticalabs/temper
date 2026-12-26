package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Option;


/// temper#625: the usual run time of a job's shape beside the run deadline of one submit, as the submit answer carries it.
/// `atLeast`: the median is a run that ended at its own deadline, so the true run time is that or more.
public record UsualRun(long medianSeconds, long deadlineSeconds, boolean atLeast) {
    public static UsualRun usualRun(long medianSeconds, long deadlineSeconds, boolean atLeast) {
        return new UsualRun(medianSeconds, deadlineSeconds, atLeast);
    }

    /// The hint for a submit, none unless the median is above 70 % of the deadline.
    public static Option<UsualRun> nearDeadline(double medianSeconds, long deadlineSeconds, boolean atLeast) {
        return medianSeconds * 10 > deadlineSeconds * 7
               ? Option.some(usualRun(Math.round(medianSeconds), deadlineSeconds, atLeast))
               : Option.none();
    }
}

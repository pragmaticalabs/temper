package org.pragmatica.temper.v2.temperd.agents;

import java.util.List;

/// The relational slot-fill invariant (C-QUEUE-CONVOY, #394): the time to fill a slot does not grow with the queue length. A single sample's
/// wall-clock max measures host noise, so it is no pass criterion; the enforcer is the comparison across queue lengths, at the p90 and at the
/// median. A scan that costs per queued item moves every sample at the large N, so both statistics move; one stalled sample moves neither.
/// The hang guard is a timeout, never the invariant: it only fires when a sample exceeds `HANG_FACTOR` times the p90 at the small N.
final class SlotFillStatistic {
    /// Derived from 105 recorded runs of this test (v2-out, 2026-12-16; history in w394-report.md): 103 organic runs peak at a p90 difference of 501 ms and a
    /// median difference of 338 ms; the two convoy-mutant runs (cnvb-red1, cnvc-redold) sit at p90 1311 / 1580 ms and median 771 / 1254 ms. Each bound is the
    /// geometric mean of the organic peak and the weakest mutant, about 1.6x above the noise and 1.6x below the convoy.
    static final long P90_ALLOWANCE_MILLIS = 800;
    static final long MEDIAN_ALLOWANCE_MILLIS = 500;
    /// Organic peak 3.6x the small-N p90 (the #394 stall), convoy mutants 4.3-5.2x: the guard sits above both, so it is a timeout and never the enforcer.
    static final int HANG_FACTOR = 10;

    private SlotFillStatistic() {}

    /// The violated criteria, one message each; empty when the fills at `atLarge` are within the allowances of the fills at `atSmall`.
    static List<String> violations(List<Long> atSmall, List<Long> atLarge) {
        var p90Difference = percentile(atLarge, 0.9) - percentile(atSmall, 0.9);
        var medianDifference = percentile(atLarge, 0.5) - percentile(atSmall, 0.5);
        var hangLimit = HANG_FACTOR * percentile(atSmall, 0.9);
        var largestLarge = atLarge.stream().mapToLong(Long::longValue).max().orElse(0);

        return List.of(check(p90Difference > P90_ALLOWANCE_MILLIS, "p90 difference " + p90Difference + " ms exceeds " + P90_ALLOWANCE_MILLIS),
                       check(medianDifference > MEDIAN_ALLOWANCE_MILLIS, "median difference " + medianDifference + " ms exceeds " + MEDIAN_ALLOWANCE_MILLIS),
                       check(largestLarge > hangLimit, "hang guard: sample " + largestLarge + " ms exceeds " + HANG_FACTOR + " x p90 at the small N = " + hangLimit))
                   .stream()
                   .filter(message -> !message.isEmpty())
                   .toList();
    }

    /// The tail, not the mean: a lock that holds the queue (the old width) moved the median by 771 ms, inside the allowance, and the tail by 1.3 s (C-V277-R1);
    /// both are kept, so a mutant that moves only one of them is still caught.
    static long percentile(List<Long> values, double fraction) {
        return values.stream().sorted().toList().get((int) Math.ceil(values.size() * fraction) - 1);
    }

    private static String check(boolean violated, String message) {
        return violated ? message : "";
    }
}

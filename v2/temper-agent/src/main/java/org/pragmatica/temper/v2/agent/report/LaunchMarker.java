package org.pragmatica.temper.v2.agent.report;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The moment the unit's run began, in epoch nanoseconds, as the unit wrote it as TEXT (`<out>/marker`; the file's own modification time is never read, a copied marker keeps its text but gets a fresh mtime): the
/// run's reports are exactly the files written strictly after it (C-V213-R1 item 1, v1's `MarkerEpoch` and `ReportSelection.newerThan`). A report the repository committed has an older mtime and is not this run's.
public record LaunchMarker(long nanos) {
    public static Result<LaunchMarker> launchMarker(long nanos) {
        return nanos > 0
               ? Result.success(new LaunchMarker(nanos))
               : Causes.cause("launch marker " + nanos + " is not a moment").result();
    }

    /// Whether a file last modified at `modifiedNanos` was written after the run began.
    public boolean precedes(long modifiedNanos) {
        return modifiedNanos > nanos;
    }
}

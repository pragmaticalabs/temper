package org.pragmatica.temper.v2.protocol.record;

import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The record's summary (VR1): the first failures, up to 50 tests, and the first error, up to 4 KiB, cut on a line boundary
/// (#69): never half a line, so a reader never sees a torn stack frame. A first line that alone exceeds 4 KiB is cut at the
/// largest code-point boundary that fits (marked guess: the design names no rule for it).
///
/// C-PARITY adds what a lane needs without ssh: `modules`, the per-module testcase, failed and skipped counts (at most 500 rows), and `failureDetails`, the class, method and message of each of
/// the first 50 failures (`failures` names the same tests, in the same order). Nothing is cut silently: `rowsTruncated` is how many module rows the 500-row cap dropped (the `rows_truncated=N` marker), `failuresTotal` is the
/// exact number of failing tests the run's reports name (read before any cut), and `failuresNotShown` is how many of them have no detail here (`failuresTotal` minus the details: the "N more failures not shown" marker). That is all
/// the summary guarantees about them: the archive's `reports.xml` holds every report unless the archive's bound cut it, and `reportsCutBytes` is the bytes of `reports.xml` that cut took (0: none), so a failure not shown here may be
/// among them. Absence is never null (the protocol's one rule): a record that lacks them does not read, and the only writers are the seal's `summary` factories, which give empty lists.
public record Summary(List<String> failures,
                      String firstError,
                      List<ModuleCount> modules,
                      List<FailureDetail> failureDetails,
                      int rowsTruncated,
                      int failuresTotal,
                      int failuresNotShown,
                      long reportsCutBytes) {
    public static final int MAX_FAILURES = 50;
    public static final int MAX_ERROR_BYTES = 4096;
    public static final int MAX_MODULES = 500;

    private static final Cause UNBOUNDED = Causes.cause("A summary holds at most 50 failures and 4096 bytes of first error, 500 module rows, a detail for no more than its failures, and a total no smaller than the failures it names");

    /// Every way in is bounded by the type itself: the canonical constructor refuses what `summary` would have cut. A
    /// constructor has no failure channel but an exception; the JSON read turns it into a typed failure.
    public Summary(List<String> failures,
                   String firstError,
                   List<ModuleCount> modules,
                   List<FailureDetail> failureDetails,
                   int rowsTruncated,
                   int failuresTotal,
                   int failuresNotShown,
                   long reportsCutBytes) {
        failures = List.copyOf(bounded(failures,
                                       firstError,
                                       modules,
                                       failureDetails,
                                       rowsTruncated,
                                       failuresTotal,
                                       failuresNotShown,
                                       reportsCutBytes).unwrap());
        this.failures = failures;
        this.firstError = firstError;
        this.modules = List.copyOf(modules);
        this.failureDetails = List.copyOf(failureDetails);
        this.rowsTruncated = rowsTruncated;
        this.failuresTotal = failuresTotal;
        this.failuresNotShown = failuresNotShown;
        this.reportsCutBytes = reportsCutBytes;
        Components.nonNull(this);
    }

    public static Summary summary(List<String> failures, String firstError) {
        return summary(failures, firstError, List.of(), List.of());
    }

    public static Summary summary(List<String> failures,
                                  String firstError,
                                  List<ModuleCount> modules,
                                  List<FailureDetail> failureDetails) {
        return new Summary(failures.stream().limit(MAX_FAILURES).toList(),
                           cutOnLine(firstError, MAX_ERROR_BYTES),
                           modules.stream().limit(MAX_MODULES).toList(),
                           failureDetails.stream().limit(MAX_FAILURES).toList(),
                           Math.max(0, modules.size() - MAX_MODULES),
                           failures.size(),
                           Math.max(0,
                                    failures.size() - Math.min(failureDetails.size(), MAX_FAILURES)),
                           0);
    }

    /// The same summary saying that the archive's `reports.xml` lost `bytes` to the archive's bound (`ArchiveRef.cuts`, the member `reports.xml`): what is in `failureDetails` was read before the cut, and a failing test beyond the details may be among the bytes the cut took.
    public Summary withReportsCut(long bytes) {
        return new Summary(failures,
                           firstError,
                           modules,
                           failureDetails,
                           rowsTruncated,
                           failuresTotal,
                           failuresNotShown,
                           Math.max(0, bytes));
    }

    private static Result<List<String>> bounded(List<String> failures,
                                                String firstError,
                                                List<ModuleCount> modules,
                                                List<FailureDetail> details,
                                                int rowsTruncated,
                                                int failuresTotal,
                                                int failuresNotShown,
                                                long reportsCutBytes) {
        return Verify.ensure(firstError, Verify.Is::notNull, UNBOUNDED)
                     .filter(UNBOUNDED,
                             text -> utf8Length(text) <= MAX_ERROR_BYTES)
                     .flatMap(_ -> Verify.ensure(failures, Verify.Is::notNull, UNBOUNDED))
                     .filter(UNBOUNDED,
                             list -> list.size() <= MAX_FAILURES
                                     && modules.size() <= MAX_MODULES
                                     && details.size() <= MAX_FAILURES
                                     && rowsTruncated >= 0
                                     && failuresTotal >= list.size()
                                     && failuresNotShown >= 0
                                     && failuresNotShown <= failuresTotal
                                     && reportsCutBytes >= 0);
    }

    public static Summary empty() {
        return summary(List.of(), "");
    }

    static String cutOnLine(String text, int maxBytes) {
        return utf8Length(text) <= maxBytes
               ? text
               : wholeLines(text, maxBytes);
    }

    private static String wholeLines(String text, int maxBytes) {
        var kept = new StringBuilder();

        for (var line : text.split("(?<=\n)")) {
            if (utf8Length(kept.toString()) + utf8Length(line) > maxBytes) {
                break;
            }

            kept.append(line);
        }

        return kept.isEmpty()
               ? codePointPrefix(text, maxBytes)
               : kept.toString();
    }

    private static String codePointPrefix(String text, int maxBytes) {
        var prefix = new StringBuilder();

        for (var codePoint : text.codePoints().toArray()) {
            var next = new String(Character.toChars(codePoint));

            if (utf8Length(prefix.toString()) + utf8Length(next) > maxBytes) {
                break;
            }

            prefix.append(next);
        }

        return prefix.toString();
    }

    private static int utf8Length(String text) {
        return text.codePoints()
                   .map(Summary::utf8Bytes)
                   .sum();
    }

    private static int utf8Bytes(int codePoint) {
        return codePoint < 0x80
               ? 1
               : codePoint < 0x800
                 ? 2
                 : codePoint < 0x10000
                   ? 3
                   : 4;
    }
}

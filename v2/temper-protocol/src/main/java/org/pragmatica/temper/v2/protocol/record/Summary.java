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
public record Summary(List<String> failures, String firstError) {
    public Summary(List<String> failures, String firstError) {
        this.failures = failures;
        this.firstError = firstError;
        Components.nonNull(this);
    }

    public static final int MAX_FAILURES = 50;
    public static final int MAX_ERROR_BYTES = 4096;

    private static final Cause UNBOUNDED = Causes.cause("A summary holds at most 50 failures and 4096 bytes of first error");

    /// Every way in is bounded by the type itself: the canonical constructor refuses what `summary` would have cut. A
    /// constructor has no failure channel but an exception; the JSON read turns it into a typed failure.
    public Summary(List<String> failures, String firstError) {
        failures = List.copyOf(bounded(failures, firstError).unwrap());
        this.failures = failures;
        this.firstError = firstError;
        Components.nonNull(this);
    }

    public static Summary summary(List<String> failures, String firstError) {
        return new Summary(failures.stream().limit(MAX_FAILURES).toList(),
                           cutOnLine(firstError, MAX_ERROR_BYTES));
    }

    private static Result<List<String>> bounded(List<String> failures, String firstError) {
        return Verify.ensure(firstError, Verify.Is::notNull, UNBOUNDED)
                     .filter(UNBOUNDED,
                             text -> utf8Length(text) <= MAX_ERROR_BYTES)
                     .flatMap(_ -> Verify.ensure(failures, Verify.Is::notNull, UNBOUNDED))
                     .filter(UNBOUNDED,
                             list -> list.size() <= MAX_FAILURES);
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

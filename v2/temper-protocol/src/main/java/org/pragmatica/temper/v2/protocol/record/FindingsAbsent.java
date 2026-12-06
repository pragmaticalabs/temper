package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The record's statement that its findings (`counts`, `manifest`, `summary`) were not read (C-SEAL-FINDINGS): the reason, in one line, and
/// nothing else. Those three components of a record that carries this are the empty ones (`Counts.none()`, `ManifestResult.unspecified()`,
/// `Summary.empty()`), and a reader must not take them for a run that counted zero: `VerdictRules` never lets such a record PASS (rule 10).
/// The reasons the agent writes: `no run` (a lost or never-started unit), `not expected` (the spec runs no test goal: no reports to read), `not produced` (an ended unit whose reports nobody produced),
/// `unreadable: <cause>` (the reports exist and could not be read). A record whose findings were read carries none.
public record FindingsAbsent(String reason) {
    public static final int MAX_REASON_BYTES = 256;

    private static final Cause UNBOUNDED = Causes.cause("A findings-absent reason is one non-blank line of at most 256 bytes");

    /// Every way in is bounded by the type itself: the canonical constructor refuses what `findingsAbsent` would have cut (a blank reason, a line
    /// break, more than 256 bytes). A constructor has no failure channel but an exception; the JSON read turns it into a typed failure.
    public FindingsAbsent(String reason) {
        this.reason = bounded(reason).unwrap();
        Components.nonNull(this);
    }

    /// A lost or never-started unit: nothing ran, so there is nothing to read.
    public static FindingsAbsent noRun() {
        return new FindingsAbsent("no run");
    }

    /// A unit whose spec expects no reports (`Spec.expectsFindings`): there is nothing to read, and nothing is missing.
    public static FindingsAbsent notExpected() {
        return new FindingsAbsent("not expected");
    }

    /// An ended unit whose reports nobody produced: the source has none to give.
    public static FindingsAbsent notProduced() {
        return new FindingsAbsent("not produced");
    }

    /// An ended unit whose reports could not be read; the cause's text is cut to the bound, and the prefix keeps the reason non-blank.
    public static FindingsAbsent unreadable(String cause) {
        return new FindingsAbsent(cut("unreadable: " + cause));
    }

    /// The reason is cut on a code-point boundary to the bound and its line breaks become spaces, so a cause message of any shape is a valid
    /// reason; a blank one is refused.
    public static Result<FindingsAbsent> findingsAbsent(String reason) {
        return Verify.ensure(reason, Verify.Is::notNull, UNBOUNDED)
                     .map(FindingsAbsent::cut)
                     .flatMap(FindingsAbsent::bounded)
                     .map(FindingsAbsent::new);
    }

    private static Result<String> bounded(String reason) {
        return Verify.ensure(reason, Verify.Is::notNull, UNBOUNDED)
                     .filter(UNBOUNDED,
                             text -> !text.isBlank())
                     .filter(UNBOUNDED,
                             text -> text.indexOf('\n') < 0 && text.indexOf('\r') < 0)
                     .filter(UNBOUNDED,
                             text -> bytes(text) <= MAX_REASON_BYTES);
    }

    private static String cut(String text) {
        var flat = text.replaceAll("\\s+", " ").strip();
        var kept = new StringBuilder();

        for (var codePoint : flat.codePoints().toArray()) {
            var next = new String(Character.toChars(codePoint));

            if (bytes(kept.toString()) + bytes(next) > MAX_REASON_BYTES) {
                break;
            }

            kept.append(next);
        }

        return kept.toString();
    }

    private static int bytes(String text) {
        return text.codePoints()
                   .map(FindingsAbsent::utf8Bytes)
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

package org.pragmatica.temper.v2.protocol.verdict;

import java.util.Set;
import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What a ticket is (VR1 and §2 term 15), derived from a record, never stored in it. `Expired` is the controller's (a ticket
/// no host took before its deadline; VR1 has no rule for it, it has no unit) and `Running` is the live host-silent state
/// `RUNNING(host-silent: c)` of IB5; `VerdictRules.verdict` yields neither. `text()` is the wire form (`LOST(host-oom)`).
public sealed interface Verdict {
    Pattern WIRE = Pattern.compile("^([A-Z]+)(?:\\((.*)\\))?$");
    /// The names a writer emits with no argument: `CANCELLED`, never `CANCELLED(x)`; every other name carries one.
    Set<String> BARE = Set.of("CANCELLED", "EXPIRED", "EMPTY", "PASSED", "UNDECIDED");
    String HOST_SILENT = "host-silent: ";
    Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Not a verdict: %s");

    String text();

    /// `detail` (C-352c) is the text a seal writes when several hosts refused for different reasons: every distinct `reason@host/version`, joined by `; `, the first of them being `reason`.
    /// It stands in the wire text in place of the bare reason (`REFUSED(net-isolated-unsupported@h1/v1; run-deadline-over-max@h2/v2)`); #392 types it.
    record Refused(RefusalReason reason, Option<String> detail) implements Verdict {
        public Refused(RefusalReason reason, Option<String> detail) {
            this.reason = reason;
            this.detail = detail;
            Components.nonNull(this);
        }

        public static Refused refused(RefusalReason reason) {
            return new Refused(reason, Option.none());
        }

        public static Refused refusedWith(RefusalReason reason, String detail) {
            return new Refused(reason, Option.some(detail));
        }

        @Override
        public String text() {
            return "REFUSED(" + detail.or(reason.text()) + ")";
        }
    }

    record Cancelled() implements Verdict {
        public static Cancelled cancelled() {
            return new Cancelled();
        }

        @Override
        public String text() {
            return "CANCELLED";
        }
    }

    record Expired() implements Verdict {
        public static Expired expired() {
            return new Expired();
        }

        @Override
        public String text() {
            return "EXPIRED";
        }
    }

    record Lost(LostReason reason) implements Verdict {
        public Lost(LostReason reason) {
            this.reason = reason;
            Components.nonNull(this);
        }

        public static Lost lost(LostReason reason) {
            return new Lost(reason);
        }

        @Override
        public String text() {
            return "LOST(" + reason.text() + ")";
        }
    }

    record Failed(FailureKind kind) implements Verdict {
        public Failed(FailureKind kind) {
            this.kind = kind;
            Components.nonNull(this);
        }

        public static Failed failed(FailureKind kind) {
            return new Failed(kind);
        }

        @Override
        public String text() {
            return "FAILED(" + kind.text() + ")";
        }
    }

    record Empty() implements Verdict {
        public static Empty empty() {
            return new Empty();
        }

        @Override
        public String text() {
            return "EMPTY";
        }
    }

    /// #461, C-461-1: the seal of a record no VR1 rule matches. It reads as `INCOMPLETE` (exit 15), never as `PASSED`; the rules version it was sealed under is
    /// stored beside it (`StoredVerdict`).
    record Undecided() implements Verdict {
        public static Undecided undecided() {
            return new Undecided();
        }

        @Override
        public String text() {
            return "UNDECIDED";
        }
    }

    record Passed() implements Verdict {
        public static Passed passed() {
            return new Passed();
        }

        @Override
        public String text() {
            return "PASSED";
        }
    }

    /// `RUNNING(host-silent: <cause>)`: not a terminal verdict (IB5), the one input of VR9 row 1.
    ///
    /// The cause is one line: the reader's `(.*)` stops at a line terminator, so a cause with one would write text the reader
    /// refuses (L3). The factory flattens each line terminator to a space (design-out: the writer's output stays inside the
    /// reader's set whatever the cause); the canonical constructor refuses a cause that still has one, and the JSON read
    /// turns that exception into a typed failure.
    record Running(String hostSilentCause) implements Verdict {
        private static final Pattern LINE_TERMINATORS = Pattern.compile("[\\n\\r\\u0085\\u2028\\u2029]");
        private static final Pattern ONE_LINE = Pattern.compile(".*");

        private static final Fn1<Cause, String> NOT_ONE_LINE = Causes.forOneValue("A host-silent cause is one line: %s");

        public Running(String hostSilentCause) {
            hostSilentCause = oneLine(hostSilentCause).unwrap();
            this.hostSilentCause = hostSilentCause;
            Components.nonNull(this);
        }

        public static Running running(String hostSilentCause) {
            return new Running(LINE_TERMINATORS.matcher(hostSilentCause).replaceAll(" "));
        }

        private static Result<String> oneLine(String cause) {
            return Verify.ensure(cause, Verify.Is::notNull, NOT_ONE_LINE).flatMap(text -> Verify.ensure(text,
                                                                                                        Verify.Is::matches,
                                                                                                        ONE_LINE,
                                                                                                        NOT_ONE_LINE));
        }

        @Override
        public String text() {
            return "RUNNING(host-silent: " + hostSilentCause + ")";
        }
    }

    /// `OVERDUE(host-silent)` (#329, CTO ruling): a RUNNING row past its backstop bound that no transaction has yet written `LOST(host-unsealed)`. It is derived on read, never
    /// stored, and not a terminal state of the ticket: a late upload from its host still ends it `INGESTED`, and the next transaction that touches the row writes the `LOST`.
    /// A waiter ends its wait on it and reports it by name.
    record Overdue() implements Verdict {
        public static Overdue overdue() {
            return new Overdue();
        }

        @Override
        public String text() {
            return "OVERDUE(host-silent)";
        }
    }

    /// The one reader of a verdict's wire form; a name this protocol does not serve is a failure (CLI exit 32).
    static Result<Verdict> verdict(String text) {
        var matcher = WIRE.matcher(text);

        return matcher.matches()
               ? named(matcher.group(1),
                       Option.option(matcher.group(2)),
                       text)
               : UNKNOWN.apply(text).result();
    }

    /// The wire reader a JSON mapper calls.
    static Verdict fromWire(String text) {
        return verdict(text).unwrap();
    }

    /// A bare name with an argument and an argued name without one are texts no writer emits.
    private static Result<Verdict> named(String name, Option<String> argument, String text) {
        return BARE.contains(name) == argument.isPresent()
               ? UNKNOWN.apply(text).result()
               : argued(name, argument.or(""), text);
    }

    private static Result<Verdict> hostSilent(String argument, String text) {
        return argument.startsWith(HOST_SILENT)
               ? Result.success(Running.running(argument.replaceFirst("^host-silent: ", "")))
               : UNKNOWN.apply(text).result();
    }

    /// A bare reason, or a detail whose text before the first `@` is the reason.
    private static Result<Verdict> refused(String argument) {
        var at = argument.indexOf('@');

        return at < 0
               ? RefusalReason.refusalReason(argument).map(Refused::refused)
               : RefusalReason.refusalReason(argument.substring(0, at)).map(reason -> Refused.refusedWith(reason,
                                                                                                          argument));
    }

    private static Result<Verdict> argued(String name, String argument, String text) {
        return switch (name) {
            case "REFUSED" -> refused(argument);
            case "LOST" -> LostReason.lostReason(argument).map(Lost::lost);
            case "FAILED" -> FailureKind.failureKind(argument).map(Failed::failed);
            case "RUNNING" -> hostSilent(argument, text);
            case "OVERDUE" -> argument.equals("host-silent")
                              ? Result.success(Overdue.overdue())
                              : UNKNOWN.apply(text).result();
            case "CANCELLED" -> Result.success(Cancelled.cancelled());
            case "EXPIRED" -> Result.success(Expired.expired());
            case "EMPTY" -> Result.success(Empty.empty());
            case "PASSED" -> Result.success(Passed.passed());
            case "UNDECIDED" -> Result.success(Undecided.undecided());
            default -> UNKNOWN.apply(text).result();
        };
    }
}

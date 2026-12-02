package org.pragmatica.temper.v2.protocol.verdict;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;


/// What a ticket is (VR1 and §2 term 15), derived from a record, never stored in it. `Expired` is the controller's (a ticket
/// no host took before its deadline; VR1 has no rule for it, it has no unit) and `Running` is the live host-silent state
/// `RUNNING(host-silent: c)` of IB5; `VerdictRules.verdict` yields neither. `text()` is the wire form (`LOST(host-oom)`).
public sealed interface Verdict {
    Pattern WIRE = Pattern.compile("^([A-Z]+)(?:\\((.*)\\))?$");
    Fn1<Cause, String> UNKNOWN = Causes.forOneValue("Not a verdict: %s");
    String text();

    record Refused(RefusalReason reason) implements Verdict {
        public static Refused refused(RefusalReason reason) {
            return new Refused(reason);
        }

        @Override
        public String text() {
            return "REFUSED(" + reason.text() + ")";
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
        public static Lost lost(LostReason reason) {
            return new Lost(reason);
        }

        @Override
        public String text() {
            return "LOST(" + reason.text() + ")";
        }
    }

    record Failed(FailureKind kind) implements Verdict {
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
    record Running(String hostSilentCause) implements Verdict {
        public static Running running(String hostSilentCause) {
            return new Running(hostSilentCause);
        }

        @Override
        public String text() {
            return "RUNNING(host-silent: " + hostSilentCause + ")";
        }
    }

    /// The one reader of a verdict's wire form; a name this protocol does not serve is a failure (CLI exit 32).
    static Result<Verdict> verdict(String text) {
        var matcher = WIRE.matcher(text);

        return matcher.matches()
               ? named(matcher.group(1),
                       Option.option(matcher.group(2)).or(""),
                       text)
               : UNKNOWN.apply(text).result();
    }

    /// The wire reader a JSON mapper calls.
    static Verdict fromWire(String text) {
        return verdict(text).unwrap();
    }

    private static Result<Verdict> named(String name, String argument, String text) {
        return switch (name) {
            case "REFUSED" -> RefusalReason.refusalReason(argument).map(Refused::refused);
            case "LOST" -> LostReason.lostReason(argument).map(Lost::lost);
            case "FAILED" -> FailureKind.failureKind(argument).map(Failed::failed);
            case "RUNNING" -> Result.success(Running.running(argument.replaceFirst("^host-silent: ", "")));
            case "CANCELLED" -> Result.success(Cancelled.cancelled());
            case "EXPIRED" -> Result.success(Expired.expired());
            case "EMPTY" -> Result.success(Empty.empty());
            case "PASSED" -> Result.success(Passed.passed());
            default -> UNKNOWN.apply(text).result();
        };
    }
}

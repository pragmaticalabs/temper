package org.pragmatica.temper.v2.terms;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;


/// Why a `temper-terms` command gave no value. Each failure names the command (`get memtotal`, `derive agent xmx`); there is
/// never a default value.
public sealed interface TermsError extends Cause {
    /// The program ran and refused: a non-zero exit (82 `memtotal-drop`, 83 for a terms-file or install refusal, r2 §1.1-1.3;
    /// a signal reads as 128 + the signal number).
    record CommandFailed(String command, int exitCode, String message) implements TermsError {
        static final Fn2<CommandFailed, String, Integer> FACTORY = Causes.forTwoValues("temper-terms %s exited with %s",
                                                                                       CommandFailed::new);

        static CommandFailed commandFailed(String command, int exitCode) {
            return FACTORY.apply(command, exitCode);
        }
    }

    /// The program could not be started or read: absent, not executable, or the read was interrupted. It carries the
    /// underlying failure as `origin` and does not print it; rc4's JBCT-CAUSE-04 still wants `origin` in the template, so the
    /// rule is suppressed on this record (the documented workaround for a `Cause.Wrapped`).
    @SuppressWarnings("JBCT-CAUSE-04")
    record NotRun(String command, Cause origin, String message) implements TermsError, Cause.Wrapped {
        static final Fn2<NotRun, String, Cause> FACTORY = Causes.forTwoValues("temper-terms %s could not run",
                                                                              NotRun::new);

        static NotRun notRun(String command, Cause origin) {
            return FACTORY.apply(command, origin);
        }
    }

    /// The program was still running when the call's bound ran out, so it and its descendants were killed (C-T1-BOUND). The
    /// caller reads it as unreadable terms: there is never a default.
    record TimedOut(String command, long boundMillis, String message) implements TermsError {
        static final Fn2<TimedOut, String, Long> FACTORY = Causes.forTwoValues("temper-terms %s did not finish within %s ms",
                                                                               TimedOut::new);

        static TimedOut timedOut(String command, long boundMillis) {
            return FACTORY.apply(command, boundMillis);
        }
    }

    /// Exit 0 with output that is not `^[0-9]+\n$` (`sha256`: `^[0-9a-f]{64}\n$`): two numbers, a suffix, a sign, an empty output, no final newline. The
    /// output is carried as an excerpt, newlines escaped.
    record BadOutput(String command, String output, String message) implements TermsError {
        private static final int EXCERPT_LENGTH = 40;

        static final Fn2<BadOutput, String, String> FACTORY = Causes.forTwoValues("temper-terms %s printed something other than the one value its contract allows: %s",
                                                                                  BadOutput::new);

        static BadOutput badOutput(String command, String output) {
            return FACTORY.apply(command, excerpt(output));
        }

        private static String excerpt(String output) {
            var escaped = output.replace("\n", "\\n");

            return escaped.length() <= EXCERPT_LENGTH
                   ? "\"" + escaped + "\""
                   : "\"" + escaped.substring(0, EXCERPT_LENGTH) + "...\"";
        }
    }

    /// Exit 0 with digits and a final newline, but a number beyond what a `long` holds. `origin` is the parse failure
    /// (JBCT-CAUSE-04 is suppressed here for the same reason as on `NotRun`).
    @SuppressWarnings("JBCT-CAUSE-04")
    record OutOfRange(String command, Cause origin, String message) implements TermsError, Cause.Wrapped {
        static final Fn2<OutOfRange, String, Cause> FACTORY = Causes.forTwoValues("temper-terms %s printed a number beyond 2^63-1",
                                                                                  OutOfRange::new);

        static OutOfRange outOfRange(String command, Cause origin) {
            return FACTORY.apply(command, origin);
        }
    }
}

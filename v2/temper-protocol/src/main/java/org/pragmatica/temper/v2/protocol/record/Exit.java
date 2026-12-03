package org.pragmatica.temper.v2.protocol.record;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.check.Components;


/// How a unit ended (AD5's table): `exited(rc) | oom | timeout | stopped(signal) | refused(reason) | lost(reason)`.
public sealed interface Exit {
    /// True only for `exited(0)`: the one exit that rule 9 turns into `PASSED`.
    default boolean exitedZero() {
        return this instanceof Exited exited && exited.rc() == 0;
    }

    record Exited(int rc) implements Exit {
        public static Exited exited(int rc) {
            return new Exited(rc);
        }
    }

    record Oom() implements Exit {
        public static Oom oom() {
            return new Oom();
        }
    }

    record Timeout() implements Exit {
        public static Timeout timeout() {
            return new Timeout();
        }
    }

    record Stopped(String signal) implements Exit {
        public Stopped(String signal) {
            this.signal = signal;
            Components.nonNull(this);
        }

        private static final Pattern SIGNAL = Pattern.compile("^SIG[A-Z0-9]+$");
        private static final Fn1<Cause, String> NOT_A_SIGNAL = Causes.forOneValue("Not a signal name: %s");

        /// Every way in is checked by the type itself: the canonical constructor refuses what `stopped` refuses. A constructor
        /// has no failure channel but an exception; the JSON read turns it into a typed failure.
        public Stopped(String signal) {
            signal = checked(signal).unwrap();
            this.signal = signal;
            Components.nonNull(this);
        }

        public static Result<Stopped> stopped(String signal) {
            return checked(signal).map(Stopped::new);
        }

        private static Result<String> checked(String signal) {
            return Verify.ensure(signal, Verify.Is::present, NOT_A_SIGNAL).flatMap(text -> Verify.ensure(text,
                                                                                                         Verify.Is::matches,
                                                                                                         SIGNAL,
                                                                                                         NOT_A_SIGNAL));
        }
    }

    record Refused(RefusalReason reason) implements Exit {
        public Refused(RefusalReason reason) {
            this.reason = reason;
            Components.nonNull(this);
        }

        public Refused(RefusalReason reason) {
            this.reason = reason;
            Components.nonNull(this);
        }

        public static Refused refused(RefusalReason reason) {
            return new Refused(reason);
        }
    }

    record Lost(LostReason reason) implements Exit {
        public Lost(LostReason reason) {
            this.reason = reason;
            Components.nonNull(this);
        }

        public Lost(LostReason reason) {
            this.reason = reason;
            Components.nonNull(this);
        }

        public static Lost lost(LostReason reason) {
            return new Lost(reason);
        }
    }
}

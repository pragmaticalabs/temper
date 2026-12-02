package org.pragmatica.temper.v2.protocol.record;

import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;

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
        private static final Pattern SIGNAL = Pattern.compile("^SIG[A-Z0-9]+$");
        private static final Fn1<Cause, String> NOT_A_SIGNAL = Causes.forOneValue("Not a signal name: %s");

        public static Result<Stopped> stopped(String signal) {
            return Verify.ensure(signal,
                                 Verify.Is::matches,
                                 SIGNAL,
                                 NOT_A_SIGNAL)
                         .map(Stopped::new);
        }
    }

    record Refused(RefusalReason reason) implements Exit {
        public static Refused refused(RefusalReason reason) {
            return new Refused(reason);
        }
    }

    record Lost(LostReason reason) implements Exit {
        public static Lost lost(LostReason reason) {
            return new Lost(reason);
        }
    }
}

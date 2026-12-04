package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// Why one read of the controller gave no answer, and the ONE table that says what a wait does with it (C-S5M-WAIT: a wait
/// retries only what can heal). `heals()` is the retry column, `code()` the exit code of a verb that ends on it (§10.2).
/// STUB, red first: every failure heals and the status table reads every non-200 as unreached.
public sealed interface ReadFailure extends Cause {
    int code();
    boolean heals();

    static Result<Unit> ofStatus(int status, String path) {
        return status == 200
               ? Result.success(Unit.unit())
               : Unreachable.unreachable("the controller answered " + status).result();
    }

    record Missing(String message) implements ReadFailure {
        public static Missing missing(String message) {
            return new Missing(message);
        }

        @Override
        public int code() {
            return 1;
        }

        @Override
        public boolean heals() {
            return true;
        }
    }

    record Auth(String message) implements ReadFailure {
        public static Auth auth(String message) {
            return new Auth(message);
        }

        @Override
        public int code() {
            return ExitCodes.AUTH;
        }

        @Override
        public boolean heals() {
            return true;
        }
    }

    record Unreachable(String message) implements ReadFailure {
        public static Unreachable unreachable(String message) {
            return new Unreachable(message);
        }

        @Override
        public int code() {
            return ExitCodes.exitCode(WaitOutcome.UNREACH);
        }

        @Override
        public boolean heals() {
            return true;
        }
    }

    record Protocol(String message) implements ReadFailure {
        public static Protocol protocol(String message) {
            return new Protocol(message);
        }

        @Override
        public int code() {
            return ExitCodes.PROTOCOL;
        }

        @Override
        public boolean heals() {
            return true;
        }
    }
}

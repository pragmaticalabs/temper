package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// Why one read of the controller gave no answer, and the ONE table that says what a wait does with it (C-S5M-WAIT: a wait
/// retries only what can heal). `heals()` is the retry column, `code()` the exit code of a verb that ends on it (§10.2).
/// The rows of `ofStatus`: 200 is read; 401 and 403 end it (`Auth`, 31); 404 ends it (`Missing`, 30, naming the path); every other
/// status, the 5xx among them, and every connection failure or timeout is `Unreachable` (21), retried and counted. MARKED GUESS:
/// 3xx and the other 4xx are `Unreachable` too, the ruling names no other row.
public sealed interface ReadFailure extends Cause {
    int code();
    boolean heals();

    static Result<Unit> ofStatus(int status, String path) {
        return switch (status) {
            case 200 -> Result.success(Unit.unit());
            case 401, 403 -> Auth.auth(status, "the controller refused the key (" + status + ") at " + path).result();
            case 404 -> Missing.missing(path, "the controller has no " + path + " (404)").result();
            default -> Unreachable.unreachable(status, "the controller answered " + status + " at " + path).result();
        };
    }

    record Missing(String path, String message) implements ReadFailure {
        public static Missing missing(String path, String message) {
            return new Missing(path, message);
        }

        @Override
        public int code() {
            return ExitCodes.USAGE;
        }

        @Override
        public boolean heals() {
            return false;
        }
    }

    record Auth(int status, String message) implements ReadFailure {
        public static Auth auth(int status, String message) {
            return new Auth(status, message);
        }

        @Override
        public int code() {
            return ExitCodes.AUTH;
        }

        @Override
        public boolean heals() {
            return false;
        }
    }

    record Unreachable(int status, String message) implements ReadFailure {
        public static Unreachable unreachable(int status, String message) {
            return new Unreachable(status, message);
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

    record Protocol(String reading, String message) implements ReadFailure {
        public static Protocol protocol(String reading, String message) {
            return new Protocol(reading, message);
        }

        @Override
        public int code() {
            return ExitCodes.PROTOCOL;
        }

        @Override
        public boolean heals() {
            return false;
        }
    }
}

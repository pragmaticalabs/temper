package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// Why one read of the controller gave no answer, and the ONE table that says what a wait does with it (C-S5M-WAIT: a wait
/// retries only what can heal). `heals()` is the retry column, `code()` the exit code of a verb that ends on it (§10.2), `end()`
/// the end of a wait that stops on it (its result file carries that code, F3).
/// The rows of `ofStatus` (CLOSED, C-S5M-WP4): 200 is read; 401 and 403 end it (`Auth`, 31); 404 ends it (`Missing`, 30, naming
/// the path); 408, 429 and every 5xx, and every connection failure or timeout, are `Unreachable` (21), retried and counted; every
/// other status (3xx, the remaining 4xx, a 2xx that is not 200) is `Protocol` (32), terminal, naming the status.
public sealed interface ReadFailure extends Cause {
    int code();
    boolean heals();
    /// How a wait that ends on this failure ends; for a failure that heals, the end once the unreach limit is reached.
    WaitEnd end();

    static Result<Unit> ofStatus(int status, String path) {
        return switch (status) {
            case 200 -> Result.success(Unit.unit());
            case 401, 403 -> Auth.auth(status, "the controller refused the key (" + status + ") at " + path).result();
            case 404 -> Missing.missing(path, "the controller has no " + path + " (404)").result();
            case 408, 429 -> Unreachable.unreachable(status, "the controller answered " + status + " at " + path).result();
            default -> status >= 500 && status <= 599
                       ? Unreachable.unreachable(status, "the controller answered " + status + " at " + path).result()
                       : Protocol.protocol("status " + status,
                                           "the controller answered " + status + " at " + path + ", a status this CLI does not read").result();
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

        @Override
        public WaitEnd end() {
            return WaitEnd.USAGE;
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

        @Override
        public WaitEnd end() {
            return WaitEnd.AUTH;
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

        @Override
        public WaitEnd end() {
            return WaitEnd.UNREACH;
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

        @Override
        public WaitEnd end() {
            return WaitEnd.PROTOCOL;
        }
    }
}

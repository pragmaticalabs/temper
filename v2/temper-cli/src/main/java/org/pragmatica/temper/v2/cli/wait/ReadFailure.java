package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// Why one read of the controller gave no answer: it was not reached (counted, never a verdict), it refused the key (31) or it
/// answered something this CLI cannot read (an unknown verdict name or API version, exit 32). `code()` is the exit code a verb
/// that fails on this read ends with (§10.2).
public sealed interface ReadFailure extends Cause {
    int code();

    record Auth(String message) implements ReadFailure {
        public static Auth auth(String message) {
            return new Auth(message);
        }

        @Override
        public int code() {
            return ExitCodes.AUTH;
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
    }

    record Protocol(String message) implements ReadFailure {
        public static Protocol protocol(String message) {
            return new Protocol(message);
        }

        @Override
        public int code() {
            return ExitCodes.PROTOCOL;
        }
    }
}

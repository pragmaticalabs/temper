package org.pragmatica.temper.v2.cli.wait;

import org.pragmatica.lang.Cause;


/// Why one read of the controller gave no answer: it was not reached (counted, never a verdict) or it answered something this
/// CLI cannot read (an unknown verdict name or API version, exit 32).
public sealed interface ReadFailure extends Cause {
    record Unreachable(String message) implements ReadFailure {
        public static Unreachable unreachable(String message) {
            return new Unreachable(message);
        }
    }

    record Protocol(String message) implements ReadFailure {
        public static Protocol protocol(String message) {
            return new Protocol(message);
        }
    }
}

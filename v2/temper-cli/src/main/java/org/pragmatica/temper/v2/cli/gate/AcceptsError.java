package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.lang.Cause;


/// Why a call to the controller's accepts routes gave no answer, each with the exit code it ends a command in (§10.2).
public sealed interface AcceptsError extends Cause {
    int exitCode();

    /// Not reached, timed out or a 5xx: the controller may heal, so the gate says "unreachable", never GO (21).
    record Unreachable(String detail, String message) implements AcceptsError {
        public static Unreachable unreachable(String detail) {
            return new Unreachable(detail, detail);
        }

        @Override
        public int exitCode() {
            return 21;
        }
    }

    /// 401 or 403: the key is wrong or lacks the role (31).
    record Auth(String detail, String message) implements AcceptsError {
        public static Auth auth(String detail) {
            return new Auth(detail, detail);
        }

        @Override
        public int exitCode() {
            return 31;
        }
    }

    /// An answer this CLI cannot read, or a status it never expects (32).
    record Protocol(String detail, String message) implements AcceptsError {
        public static Protocol protocol(String detail) {
            return new Protocol(detail, detail);
        }

        @Override
        public int exitCode() {
            return 32;
        }
    }
}

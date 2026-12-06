package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the start finds of one ticket's workspace preparation (C-SSTART-B2-SOURCE), read without waiting: not begun, still running, made, or failed
/// with the cause that failed it (a `SourceError`, or the expiry of the deadline).
public sealed interface PrepareState {
    record NotBegun() implements PrepareState {
        public static NotBegun notBegun() {
            return new NotBegun();
        }
    }

    record Pending() implements PrepareState {
        public static Pending pending() {
            return new Pending();
        }
    }

    record Ready() implements PrepareState {
        public static Ready ready() {
            return new Ready();
        }
    }

    record Failed(Cause cause) implements PrepareState {
        public Failed(Cause cause) {
            this.cause = cause;
            Components.nonNull(this);
        }

        public static Failed failed(Cause cause) {
            return new Failed(cause);
        }
    }
}

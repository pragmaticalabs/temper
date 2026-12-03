package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why a host read fails: a file that is not there, a file that cannot be read, or text that is not what the kernel writes.
/// `Absent` is the one that is sometimes an answer (no ZFS module, so no ARC files); the other two are never one.
public sealed interface HostError extends Cause {
    record Absent(String path, String message) implements HostError {
        public Absent(String path, String message) {
            this.path = path;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Absent, String> FACTORY = Causes.forOneValue("No such host file: %s", Absent::new);

        public static Absent absent(String path) {
            return FACTORY.apply(path);
        }
    }

    record Unreadable(String path, String reason, String message) implements HostError {
        public Unreadable(String path, String reason, String message) {
            this.path = path;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<Unreadable, String, String> FACTORY = Causes.forTwoValues("Cannot read %s: %s", Unreadable::new);

        public static Unreadable unreadable(String path, String reason) {
            return FACTORY.apply(path, reason);
        }
    }

    record NotRun(String command, String reason, String message) implements HostError {
        public NotRun(String command, String reason, String message) {
            this.command = command;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<NotRun, String, String> FACTORY = Causes.forTwoValues("Command not run: %s: %s", NotRun::new);

        public static NotRun notRun(String command, String reason) {
            return FACTORY.apply(command, reason);
        }
    }

    record Malformed(String what, String reason, String message) implements HostError {
        public Malformed(String what, String reason, String message) {
            this.what = what;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<Malformed, String, String> FACTORY = Causes.forTwoValues("Malformed %s: %s", Malformed::new);

        public static Malformed malformed(String what, String reason) {
            return FACTORY.apply(what, reason);
        }
    }
}

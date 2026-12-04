package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why one poll fails at run time. None is fatal: the runner logs it, backs off and polls again. No text carries the key, a
/// header or a response body: a status, a reason from the JDK, or a path.
public sealed interface AgentError extends Cause {
    record Refused(int status, String message) implements AgentError {
        public Refused(int status, String message) {
            this.status = status;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Refused, Integer> FACTORY = Causes.forOneValue("The controller answered %s", Refused::new);

        public static Refused refused(int status) {
            return FACTORY.apply(status);
        }
    }

    record NoAnswer(String reason, String message) implements AgentError {
        public NoAnswer(String reason, String message) {
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<NoAnswer, String> FACTORY = Causes.forOneValue("No answer from the controller: %s",
                                                                        NoAnswer::new);

        public static NoAnswer noAnswer(String reason) {
            return FACTORY.apply(reason);
        }
    }

    record BadAnswer(String reason, String message) implements AgentError {
        public BadAnswer(String reason, String message) {
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<BadAnswer, String> FACTORY = Causes.forOneValue("The controller's answer cannot be read: %s",
                                                                         BadAnswer::new);

        public static BadAnswer badAnswer(String reason) {
            return FACTORY.apply(reason);
        }
    }

    record EpochFile(String path, String reason, String message) implements AgentError {
        public EpochFile(String path, String reason, String message) {
            this.path = path;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<EpochFile, String, String> FACTORY = Causes.forTwoValues("The epoch file %s is not usable: %s",
                                                                                  EpochFile::new);

        public static EpochFile epochFile(String path, String reason) {
            return FACTORY.apply(path, reason);
        }
    }

    record Unwired(String seam, String message) implements AgentError {
        public Unwired(String seam, String message) {
            this.seam = seam;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Unwired, String> FACTORY = Causes.forOneValue("Not wired yet: %s", Unwired::new);

        public static Unwired unwired(String seam) {
            return FACTORY.apply(seam);
        }
    }
}

package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.Fn2;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Why `Spec.parse` fails: a refusal (VR4, a verdict of its own, `REFUSED(reason)`) or a malformed spec (a bad sha, an empty
/// repo: not a verdict, a usage error, CLI exit 30).
public sealed interface SpecError extends Cause {
    /// A VR4 refusal. It carries its reason typed; the controller seals it as a record whose exit is `refused(reason)`.
    record Refused(RefusalReason reason, String message) implements SpecError {
        public Refused(RefusalReason reason, String message) {
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        public Refused(RefusalReason reason, String message) {
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn1<Refused, RefusalReason> FACTORY = Causes.forOneValue("Submit refused: %s", Refused::new);

        public static Refused refused(RefusalReason reason) {
            return FACTORY.apply(reason);
        }
    }

    record Malformed(String field, String reason, String message) implements SpecError {
        public Malformed(String field, String reason, String message) {
            this.field = field;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        public Malformed(String field, String reason, String message) {
            this.field = field;
            this.reason = reason;
            this.message = message;
            Components.nonNull(this);
        }

        static final Fn2<Malformed, String, String> FACTORY = Causes.forTwoValues("Malformed spec, %s: %s",
                                                                                  Malformed::new);

        public static Malformed malformed(String field, String reason) {
            return FACTORY.apply(field, reason);
        }
    }
}

package org.pragmatica.temper.v2.agent.gc;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;


/// Why a collection is refused before it deletes anything.
public sealed interface GcError extends Cause {
    /// A target whose name is not one entry of its directory: empty, `.`, `..`, or holding a separator.
    record Refused(String name, String message) implements GcError {
        static final Fn1<Refused, String> FACTORY = Causes.forOneValue("Refused to delete %s: not one entry of its directory",
                                                                       Refused::new);

        public static Refused refused(String name) {
            return FACTORY.apply(name);
        }
    }
}

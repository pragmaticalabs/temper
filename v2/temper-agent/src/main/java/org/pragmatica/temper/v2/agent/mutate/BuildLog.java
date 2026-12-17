package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What a failed control's own build log says (#457), read only when the control is not green: the compiler's first error and the first Maven error, each one line.
public interface BuildLog {
    LogErrors errors();

    /// The first compiler error and the first Maven error of the log; none for either when the log holds none or could not be read.
    record LogErrors(Option<String> compile, Option<String> first) {
        public LogErrors(Option<String> compile, Option<String> first) {
            this.compile = compile;
            this.first = first;
            Components.nonNull(this);
        }

        public static LogErrors logErrors(Option<String> compile, Option<String> first) {
            return new LogErrors(compile, first);
        }
    }
}

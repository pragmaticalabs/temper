package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// How a mutate run ended and the process exit code of that ending, from the CLI's one table (`ExitCodes`).
public sealed interface MutateEnd {
    int exitCode();

    /// Every mutant has its row; a row may carry no verdict.
    record Finished(List<MutantRow> rows) implements MutateEnd {
        public Finished(List<MutantRow> rows) {
            this.rows = List.copyOf(rows);
            Components.nonNull(this);
        }

        public static Finished finished(List<MutantRow> rows) {
            return new Finished(rows);
        }

        @Override
        public int exitCode() {
            return 0;
        }
    }

    /// The control was not green: no mutant was built, no row is sealed.
    record ControlRed() implements MutateEnd {
        public static ControlRed controlRed() {
            return new ControlRed();
        }

        @Override
        public int exitCode() {
            return 0;
        }
    }
}

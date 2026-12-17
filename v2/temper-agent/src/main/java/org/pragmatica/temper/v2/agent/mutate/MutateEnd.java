package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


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

        /// MU4: exit 0 only when every row has a verdict (a survivor is a row value), else `INCOMPLETE`.
        @Override
        public int exitCode() {
            return rows.stream()
                       .allMatch(row -> row.outcome()
                                           .carriesVerdict())
                   ? ExitCodes.exitCode(WaitOutcome.OK)
                   : ExitCodes.exitCode(WaitOutcome.INCOMPLETE);
        }
    }

    /// The control was not green: no mutant was built, no row is sealed; `leg` says which of the four ways it was red (#457).
    record ControlRed(Control leg) implements MutateEnd {
        public ControlRed(Control leg) {
            this.leg = leg;
            Components.nonNull(this);
        }

        public static ControlRed controlRed(Control leg) {
            return new ControlRed(leg);
        }

        /// C-S6-SPLIT G6: its own code, distinct from killed, survived, error and `INCOMPLETE`.
        @Override
        public int exitCode() {
            return ExitCodes.exitCode(WaitOutcome.CONTROL_RED);
        }
    }
}

package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// C-S6-SPLIT G6: the control run decides whether any mutant is built. A control that is not green is `control-red`: no kill is
/// recorded and the ticket's result is that outcome, with its own CLI exit code (S1's table), not `INCOMPLETE`. Green means the
/// build passed, nothing failed and every expected class ran testcases, since a control that does not show the tests ran is no
/// baseline for a SURVIVED (marked guess: legacy bb-mutate refused such a control the same way).
public enum Control {
    GREEN,
    CONTROL_RED;
    /// The rows the record may hold: a red control voids every verdict of its run, so none is recorded and each mutant reads as
    /// `NOT-RUN` (MU4). The exit code of that result is S1's table (`ExitCodes`), wired by WP3; this WP pins the outcome and the empty record.
    public List<MutantRow> recordable(List<MutantRow> rows) {
        return switch (this) {
            case GREEN -> rows;
            case CONTROL_RED -> List.of();
        };
    }
    public static Control of(OwnRun run, List<String> expect) {
        return run.built() && !run.compileError() && run.failures()
                                                        .isEmpty() && MutantOutcomes.credited(run, expect)
               ? GREEN
               : CONTROL_RED;
    }
}

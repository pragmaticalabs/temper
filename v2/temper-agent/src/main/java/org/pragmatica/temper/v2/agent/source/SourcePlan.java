package org.pragmatica.temper.v2.agent.source;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;


/// The ordered steps job.sh executes, the one place that names them (TK3). The gate runs for a bundle source only, and only
/// unless `--no-gate` (G11); a mirror source fetches the sha instead of unbundling. Package-private (C-S4H-WIRING): the unit starts only `job.sh --phase run`
/// and the agent prepares in Java (`SourceWorkspace`), so no production path reads the plan, the facts reader or the outcome of the `prepare` phase; they pin job.sh's prepare phase for its tests.
sealed interface SourcePlan {
    static List<SourceStep> plan(boolean bundle, boolean gate, int runs) {
        return Stream.of(Stream.of(bundle
                                   ? SourceStep.UNBUNDLE
                                   : SourceStep.FETCH,
                                   SourceStep.WORKTREE,
                                   SourceStep.VERIFY,
                                   SourceStep.CONFIG_CHECK),
                         gated(bundle && gate),
                         Collections.nCopies(runs, SourceStep.RUN).stream(),
                         Stream.of(SourceStep.STATUS))
                     .flatMap(steps -> steps)
                     .toList();
    }

    private static Stream<SourceStep> gated(boolean gate) {
        return gate
               ? Stream.of(SourceStep.GATE)
               : Stream.empty();
    }

    record unused() implements SourcePlan {}
}

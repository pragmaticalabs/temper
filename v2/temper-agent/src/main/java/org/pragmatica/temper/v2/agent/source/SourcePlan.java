package org.pragmatica.temper.v2.agent.source;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;


/// The ordered steps job.sh executes, the one place that names them (TK3). A job has no gate (CTO 2026-12-12): it runs exactly the goals its ticket names. A bundle source unbundles, a mirror source fetches the sha instead.
/// Package-private (C-S4H-WIRING): the unit starts only `job.sh --phase run`
/// and the agent prepares in Java (`SourceWorkspace`), so no production path reads the plan, the facts reader or the outcome of the `prepare` phase; they pin job.sh's prepare phase for its tests.
sealed interface SourcePlan {
    static List<SourceStep> plan(boolean bundle, int runs) {
        return Stream.of(Stream.of(bundle
                                   ? SourceStep.UNBUNDLE
                                   : SourceStep.FETCH,
                                   SourceStep.WORKTREE,
                                   SourceStep.VERIFY,
                                   SourceStep.CONFIG_CHECK),
                         Collections.nCopies(runs, SourceStep.RUN).stream(),
                         Stream.of(SourceStep.STATUS))
                     .flatMap(steps -> steps)
                     .toList();
    }

    record unused() implements SourcePlan {}
}

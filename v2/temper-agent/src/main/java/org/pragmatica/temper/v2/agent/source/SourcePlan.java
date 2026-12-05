package org.pragmatica.temper.v2.agent.source;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;


/// The ordered steps job.sh executes, the one place that names them (TK3). The gate runs for a bundle source only, and only
/// unless `--no-gate` (G11); a mirror source fetches the sha instead of unbundling.
public sealed interface SourcePlan {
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

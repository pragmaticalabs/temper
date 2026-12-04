package org.pragmatica.temper.v2.agent.source;

import java.util.List;


/// The ordered steps job.sh executes, the one place that names them (TK3).
public sealed interface SourcePlan {
    static List<SourceStep> plan(boolean bundle, boolean gate, int runs) {
        return List.of();
    }

    record unused() implements SourcePlan {}
}

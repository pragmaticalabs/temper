package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.MutantOutcome;


public final class MutantOutcomes {
    private MutantOutcomes() {}

    public static MutantOutcome classify(OwnRun run, List<String> expect, boolean oom, Bound.Reading bound) {
        return MutantOutcome.NOT_RUN;
    }
}

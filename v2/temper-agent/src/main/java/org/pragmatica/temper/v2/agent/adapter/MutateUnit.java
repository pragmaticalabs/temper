package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.entry.AgentError;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// The stand-in of the unwired mutate path (C-MUTATE-WIRE): the flags that turn `job.sh --phase run` into the mutate driver's launch
/// for a `mutate` spec. Until the wiring lands a mutate ticket runs as a build; this seam fails naming what it waits for, and the register
/// (`pending-seams.tsv`) says so as a REQUIRED row, so the U5 rehearsal refuses while it is here. The wiring commit deletes it.
public sealed interface MutateUnit {
    static Result<List<String>> flags(Spec spec, long budget) {
        return AgentError.Pending.pending("the mutate branch of job.sh and the job file writer (a mutate ticket runs as a build)").result();
    }

    record unused() implements MutateUnit {}
}

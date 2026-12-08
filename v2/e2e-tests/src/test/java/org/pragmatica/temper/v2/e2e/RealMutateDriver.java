package org.pragmatica.temper.v2.e2e;

import java.util.List;

import org.pragmatica.temper.v2.agent.mutate.adapter.MutateProcess;

/// `temper-agent mutate <job.json>` as `job.sh` execs it (`TEMPER_MUTATE_CMD`): the production `MutateProcess` over the model kernel. The test's only substitution is the kernel edge (`ModelKernel`).
public final class RealMutateDriver {
    private RealMutateDriver() {}

    public static void main(String[] args) {
        System.exit(MutateProcess.start(List.of(args), _ -> new ModelKernel()));
    }
}

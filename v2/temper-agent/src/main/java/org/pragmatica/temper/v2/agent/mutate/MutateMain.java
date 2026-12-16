package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;


/// `temper-mutate`'s run (MU1, G2: `job.sh` execs it): the exit code of one mutate run, from the CLI's one table. A job the driver
/// refuses is `USAGE`; a run that failed (a restore that could not be verified, a row that could not be sealed) is `LOST`, never
/// zero; otherwise the ending's own code (`MutateEnd.exitCode`): complete 0, `INCOMPLETE` 15, `control-red` 16.
public sealed interface MutateMain {
    static int run(List<MutantDef> definitions, List<String> argv, String pl, MutateDriver driver) {
        return MutateJob.mutateJob(definitions, argv, pl)
                        .onFailure(cause -> System.err.println("temper-mutate refuses the job: " + cause.message()))
                        .fold(_ -> ExitCodes.USAGE,
                              job -> ended(driver, job));
    }

    private static int ended(MutateDriver driver, MutateJob job) {
        return driver.run(job)
                     .onFailure(cause -> System.err.println("temper-mutate aborted: " + cause.message()))
                     .fold(_ -> ExitCodes.exitCode(WaitOutcome.LOST),
                           MutateEnd::exitCode);
    }

    record unused() implements MutateMain {}
}

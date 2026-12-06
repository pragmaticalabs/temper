package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;


/// `temper-mutate`: the unit's main process (MU1, G2: `job.sh` execs it).
public sealed interface MutateMain {
    static int run(List<MutantDef> definitions, List<String> argv, String pl, MutateDriver driver) {
        return 0;
    }

    record unused() implements MutateMain {}
}

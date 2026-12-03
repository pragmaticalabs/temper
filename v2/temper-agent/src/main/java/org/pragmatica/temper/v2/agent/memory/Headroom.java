package org.pragmatica.temper.v2.agent.memory;

import java.util.List;


/// AD1 (D710-712): the agent's bound at each decision.
public sealed interface Headroom {
    static long residue(long queue, long agent, List<Long> jobs) {
        return 0L;
    }

    static long h(long q, long a, long residue) {
        return 0L;
    }

    static long free(long h, long book) {
        return 0L;
    }

    record unused() implements Headroom {}
}

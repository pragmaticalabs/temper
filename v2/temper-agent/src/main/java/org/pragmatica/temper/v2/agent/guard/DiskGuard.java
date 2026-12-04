package org.pragmatica.temper.v2.agent.guard;

/// AD9 (D936): the agent refuses offers while `disk_free < disk_floor`. A refusal guard, not an admission model: it changes
/// no `H` and raises no alarm.
public sealed interface DiskGuard {
    static boolean low(long diskFree, long diskFloor) {
        return diskFree < diskFloor;
    }

    record unused() implements DiskGuard {}
}

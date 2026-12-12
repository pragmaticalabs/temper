package org.pragmatica.temper.v2.protocol.verdict;

import java.time.Duration;


/// The time between a ticket's accept and its unit's start, which the unit's `RuntimeMaxSec` does not count (it counts from the start) (#329, v331 F2). One constant for both
/// sides: it is the deadline the agent ENFORCES on the preparation of a workspace (`AgentSeams.PREPARE_DEADLINE`, handed to `Preparations`: a preparation past it is a failed one and
/// its ticket is sealed `REFUSED`), so no healthy job starts its unit later than the accept plus this. The controller's backstop (`Ticket`) adds it to the run deadline. The git and
/// fetch calls inside it are bounded by `SourceWorkspace.GIT_DEADLINE` and `HttpSourceFetch.TIMEOUT` (5 minutes each).
public sealed interface SealBound {
    Duration PREPARE = Duration.ofMinutes(10);

    record unused() implements SealBound {}
}

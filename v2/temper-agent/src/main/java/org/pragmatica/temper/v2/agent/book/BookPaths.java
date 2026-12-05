package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The names of the files in a ticket directory, and a running job's cgroup. The host paths the admission reads (`MemTotal`
/// in meminfo, the cgroup files) are `HostPath`'s, the one table (C-S2-HOSTREAD H1). The ticket directory itself
/// (`tickets/<id>/`, D448, D1023) belongs to the `TicketStore` adapter.
/// MARKED GUESS (G-a): the design names no marker for "sealed" on disk; the sealed record that D1023 buffers is `record.json`.
public sealed interface BookPaths {
    /// IB1 step 1: written when the agent accepts an offer; counts in the book.
    String ACCEPT = "accept.json";
    /// IB1 step 4: written on `running[]`; counts in the book until sealed.
    String GRANT = "grant.json";
    /// IB1 step 4: the identity of the started unit (name, `FragmentPath`, `InvocationID`), written once at start, read by every stop.
    String UNIT = "unit.json";
    /// Present once the ticket is sealed: the ticket leaves the book.
    String SEALED = "record.json";

    /// A running job's cgroup, named from the book and never matched by a label (D714); the unit is `temper-job-<id>` (D456).
    static String jobCgroup(TicketId id) {
        return Cgroups.QUEUE + "/temper-job-" + id.value() + ".service";
    }

    record unused() implements BookPaths {}
}

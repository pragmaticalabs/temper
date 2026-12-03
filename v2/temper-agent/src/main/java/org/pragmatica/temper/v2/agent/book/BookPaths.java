package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.agent.guard.ReserveGuard;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The one table of every host path the job book and the admission read (C-S2-HOSTREAD): a fixture takes its paths from here
/// and spells none. The ticket directory itself (`tickets/<id>/`, D448, D1023) belongs to the `TicketStore` adapter.
/// MARKED GUESS (G-a): the design names no marker for "sealed" on disk; the sealed record that D1023 buffers is `record.json`.
public sealed interface BookPaths {
    /// IB1 step 1: written when the agent accepts an offer; counts in the book.
    String ACCEPT = "accept.json";
    /// IB1 step 4: written on `running[]`; counts in the book until sealed.
    String GRANT = "grant.json";
    /// Present once the ticket is sealed: the ticket leaves the book.
    String SEALED = "record.json";
    /// The host's `MemTotal`, the base of the `0.75·MemTotal` bound.
    String MEMINFO = ReserveGuard.MEMINFO;

    /// A running job's cgroup, named from the book and never matched by a label (D714); the unit is `temper-job-<id>` (D456).
    static String jobCgroup(TicketId id) {
        return Cgroups.QUEUE + "/temper-job-" + id.value() + ".service";
    }

    record unused() implements BookPaths {}
}

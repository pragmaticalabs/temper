package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The names of the files in a ticket directory, and a running job's cgroup. The host paths the admission reads (`MemTotal`
/// in meminfo, the cgroup files) are `HostPath`'s, the one table (C-S2-HOSTREAD H1). The ticket directory itself
/// (`tickets/<id>/`, D448, D1023) belongs to the `TicketStore` adapter.
/// MARKED GUESS (G-a): the design names no marker for "sealed" on disk; the sealed record that D1023 buffers is `record.json`, and
/// the proof that it is on the disk is the marker `record.durable` (C-V211E).
public sealed interface BookPaths {
    /// IB1 step 1: written when the agent accepts an offer; counts in the book.
    String ACCEPT = "accept.json";
    /// IB1 step 4: written on `running[]`; counts in the book until sealed.
    String GRANT = "grant.json";
    /// IB1 step 4: the identity of the started unit (name, `FragmentPath`, `InvocationID`), written once at start, read by every stop.
    String UNIT = "unit.json";
    /// C-398c: the exit facts of the unit, written once before the seal's stop of it (`ExitFacts`), beside `unit.json` in the agent-owned ticket directory. The facts sit outside the job's out dir, so a job's own output handling cannot clobber them; tamper-proofing is not claimed (the job and the agent share one uid, #399).
    String EXIT_FACTS = "exit-facts.json";
    /// #414: the docker probe's outcome at the ticket's start (`ProbeOutcome`, one line of text), written once in the agent-owned ticket directory; the seal reads it into the record's `cause`.
    String DOCKER_PROBE = "docker-probe";
    /// The agent's own record of a cancel it received for the ticket, written before the revoke stops the unit (`Cancellation`); the seal reads it
    /// into the record's `cancelRequested`.
    String CANCEL = "cancel.json";
    /// The sealed record. Its existence alone is NOT the ticket being sealed: the entry may be only in the directory cache.
    String SEALED = "record.json";
    /// Present once `record.json` is durable (C-V211E): created, empty, only after the record's file force AND the directory sync
    /// both succeeded, and never synced itself (a lost marker is safe: the next seal re-forces and re-marks; a present one follows
    /// the directory sync). The ticket is sealed, and leaves the book, only when this is there.
    String DURABLE = "record.durable";

    record unused() implements BookPaths {}
}

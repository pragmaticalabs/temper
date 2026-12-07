package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// SEAM (TK3, C-SSTART-B2-SOURCE): the workspace of a job, prepared by the agent at the job's START and never on the poll thread (T = 60 s derives STALE, and a
/// fetch of a bundle outlasts it). `begin` starts the preparation and returns at once; `state` reads what it has come to, without waiting; a preparation that outlasts
/// its deadline reads as failed. The production implementation is the adapter `JobSources`.
public interface Preparations {
    /// Starts the preparation of the workspace of `id` at the head `spec` names, and returns without waiting for it: from the bundle named `bundleSha256` when the accept names
    /// one, else (a sha source) from the commit fetched into the host's mirror by name.
    Result<Unit> begin(TicketId id, Spec spec, Option<String> bundleSha256);
    /// What the preparation of `id` has come to now.
    PrepareState state(TicketId id);
    /// The ticket `id` cannot be prepared (its accept states no spec): its preparation is `cause`, already ended.
    Unit rejected(TicketId id, Cause cause);
    /// The preparation of `id` is over for the agent: its outcome was acted on (the unit started, or the ticket sealed).
    Unit forget(TicketId id);
}

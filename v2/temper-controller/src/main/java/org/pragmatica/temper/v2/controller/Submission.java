package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// What a ticket is from its submit on, never changed after (VR1: the spec is immutable since submit, #75).
/// `priority` is the lane's class (AD4 sorts by it, descending); `deadline` is the queue deadline (AD8); `budget` is `b`, in the
/// unit the agent reports `free` in; `source` is the bundle's sha256 the offer names; `dedupKey` is VR8's key taken at
/// submit (none for `--fresh`, `--repeat`, `mutate`, `exec`: `Spec.dedupKey`).
/// MARKED GUESSES: how `b` is resolved from `--mem` (and its default) is the Tickets slice's; the key's agent version is the one
/// the slice passes at submit.
public record Submission(TicketId id,
                         Spec spec,
                         int priority,
                         UtcInstant submittedAt,
                         UtcInstant deadline,
                         long budget,
                         Option<HostName> pin,
                         String source,
                         Option<DedupKey> dedupKey) {
    public static Submission submission(TicketId id,
                                        Spec spec,
                                        int priority,
                                        UtcInstant submittedAt,
                                        UtcInstant deadline,
                                        long budget,
                                        Option<HostName> pin,
                                        String source,
                                        Option<DedupKey> dedupKey) {
        return new Submission(id, spec, priority, submittedAt, deadline, budget, pin, source, dedupKey);
    }

    public boolean exclusive() {
        return spec.exclusive();
    }

    public boolean pinnedElsewhere(HostName host) {
        return pin.filter(pinned -> !pinned.equals(host))
                  .isPresent();
    }
}

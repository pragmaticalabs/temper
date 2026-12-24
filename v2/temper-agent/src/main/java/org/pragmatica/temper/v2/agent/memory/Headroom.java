package org.pragmatica.temper.v2.agent.memory;

import java.util.List;

import org.pragmatica.lang.Option;


/// AD1 (D710-712) and D762: the agent's bound at each decision.
///
/// - `pinned_residue = pinned(temper.slice) - pinned(temper-agent.service) - sum pinned(job cgroups)`
/// - `H = Q - A - pinned_residue`
/// - `free = H - book`; on an overbooked host, `Overbook`'s
///
/// `Q` is a plain number here: the bound taken from the terms file (C-AG4-R3 (b)), which `Cgroups.memoryMax` measures and the
/// drift guard (WP6) compares; `A` is a term (the agent unit's pinned peak with its margin), not a host reading;
/// `book` is the job book's sum of budgets (WP3).
public sealed interface Headroom {
    /// Marked guess: never below zero. The three pinned figures are read some microseconds apart, so a skew can make the
    /// difference negative; a negative residue would raise `H` above `H_nominal = Q - A` (D710), the one direction that
    /// admits more.
    static long residue(long queue, long agent, List<Long> jobs) {
        return Math.max(0,
                        queue - agent - jobs.stream().mapToLong(Long::longValue).sum());
    }

    /// Not clamped: `H <= 0` is a value the design reads (the AD1 illustration: r3's residue gave cloudbb-9 `H <= 0`).
    static long h(long q, long a, long residue) {
        return q - a - residue;
    }

    /// The one figure a poll reports and every offer is judged by. Without an overbook it is not clamped.
    static long free(long h, long book, Option<Overbook> overbook) {
        return overbook.map(over -> over.free(h, book))
                       .or(h - book);
    }

    record unused() implements Headroom {}
}

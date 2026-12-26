package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.DedupKey;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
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
                         Option<DedupKey> dedupKey,
                         Option<RebookLink> rebook,
                         Option<Forecast> forecast) {
    public static Submission submission(TicketId id,
                                        Spec spec,
                                        int priority,
                                        UtcInstant submittedAt,
                                        UtcInstant deadline,
                                        long budget,
                                        Option<HostName> pin,
                                        String source,
                                        Option<DedupKey> dedupKey) {
        return new Submission(id,
                              spec,
                              priority,
                              submittedAt,
                              deadline,
                              budget,
                              pin,
                              source,
                              dedupKey,
                              Option.none(),
                              Option.none());
    }

    /// A submission that replaces a sealed one (#538): the link names the original and the host to avoid.
    public static Submission submission(TicketId id,
                                        Spec spec,
                                        int priority,
                                        UtcInstant submittedAt,
                                        UtcInstant deadline,
                                        long budget,
                                        Option<HostName> pin,
                                        String source,
                                        Option<DedupKey> dedupKey,
                                        Option<RebookLink> rebook) {
        return new Submission(id,
                              spec,
                              priority,
                              submittedAt,
                              deadline,
                              budget,
                              pin,
                              source,
                              dedupKey,
                              rebook,
                              Option.none());
    }

    /// This submission booking `booked` instead (#576: a learned booking); everything else, the dedup key included, is unchanged.
    public Submission withBudget(long booked) {
        return new Submission(id, spec, priority, submittedAt, deadline, booked, pin, source, dedupKey, rebook, forecast);
    }

    public Submission withForecast(Option<Forecast> expected) {
        return new Submission(id, spec, priority, submittedAt, deadline, budget, pin, source, dedupKey, rebook, expected);
    }

    /// temper#624: the peak memory this job is expected to reach, never above its budget; without a forecast its budget.
    public long expectedPeak() {
        return forecast.map(expected -> Math.min(expected.peak(),
                                                 budget))
                       .or(budget);
    }

    /// What the lane asked for, in bytes: `--mem`, or the default of the kind. `budget` may be below it (temper#576).
    public long asked() {
        return spec.asked();
    }

    /// `b` of a spec with no `--mem`, by kind (#475); the submit's own default is pinned to this one by a test.
    public static long defaultBudget(JobKind kind) {
        return kind.defaultBudget();
    }

    public boolean exclusive() {
        return spec.exclusive();
    }

    /// True when `host` can never run this ticket: it is pinned elsewhere, or it is the host a re-book must not return to (a full disk).
    public boolean pinnedElsewhere(HostName host) {
        return pin.filter(pinned -> !pinned.equals(host))
                  .isPresent() || rebook.filter(link -> link.excludes(host))
                                        .isPresent();
    }

    /// True when `host` is the one a re-book ran on, whose preference is soft: it is offered the ticket only when no other host can take it.
    public boolean avoids(HostName host) {
        return rebook.filter(link -> link.avoids(host))
                     .isPresent();
    }

    /// temper#624: `peak` is the expected peak in bytes, `small` that the job is expected to be short enough for the small slot.
    public record Forecast(long peak, boolean small) {
        public static Forecast forecast(long peak, boolean small) {
            return new Forecast(peak, small);
        }
    }
}

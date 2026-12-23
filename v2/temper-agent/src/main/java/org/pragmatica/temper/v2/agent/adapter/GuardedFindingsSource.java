package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Option.option;


/// C-T492 invariant 3 (#492): the per-ticket boundary of the seal's findings read, so a seal whose read failed is never retried in a loop on restart. The incident (cloudbb-14, 2026-12-19): the
/// read of a 317 MB report ran the agent out of heap, systemd restarted it, and the restarted agent sealed the same ticket by reading the same report, until `restart-storm`.
/// Every read is counted DURABLY BEFORE it is made (`DurableAttempts`, `tickets/<id>/findings-attempts`, the archive's own mechanism, C-378), and a read that ends, whatever it returned, clears
/// the count. A read is made under a `catch` of `Throwable`: an `Error` of the read (a heap that ran out) is that ticket's `FindingsReadFailed`, and the agent goes on serving the others. A JVM that
/// dies WITHIN a read leaves it begun; a restart that finds [#LAST_ATTEMPT] reads begun and none finished makes no further read and fails with `FindingsAbandoned`. Recovery: FER (degrade forward):
/// every failure here reaches the seal as a failed read, which the seal records as `unreadable: <cause>` with empty figures (C-SEAL-FINDINGS, `Sealer.expected`), so the ticket is sealed and its
/// verdict is never a PASS. The guarantee: a ticket whose reports kill the agent costs the host at most [#LAST_ATTEMPT] restarts (under `Restarts.LIMIT`), never a loop; the mechanism is the
/// count on the disk. MARKED GUESS: two reads, as the archive's two attempts. Pinned by `FindingsReadNeverLoopsTest`.
public sealed interface GuardedFindingsSource {
    String ATTEMPTS = "findings-attempts";
    /// The read after which a ticket's read that never finished is not made again.
    long LAST_ATTEMPT = 2;

    static FindingsSource guarded(FindingsSource inner, Path tickets) {
        return new FindingsSource() {
            @Override
            public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
                var ticket = tickets.resolve(id.value());

                return DurableAttempts.counted(ticket, ATTEMPTS, uncounted(id)).flatMap(attempt -> attempted(inner,
                                                                                                             ticket,
                                                                                                             id,
                                                                                                             spec,
                                                                                                             attempt));
            }

            @Override
            public Option<String> cause(TicketId id, Option<Spec> spec, Exit exit) {
                return inner.cause(id, spec, exit);
            }
        };
    }

    /// A read beyond the last is not made: it was begun that many times already and never finished, so the ticket's findings are abandoned at once.
    private static Result<RecordFindings> attempted(FindingsSource inner,
                                                    Path ticket,
                                                    TicketId id,
                                                    Option<Spec> spec,
                                                    long attempt) {
        return attempt > LAST_ATTEMPT
               ? UnitError.FindingsAbandoned.findingsAbandoned(id.value(),
                                                               attempt - 1)
                                            .result()
               : ended(ticket, id, read(inner, id, spec));
    }

    /// The read's own result once its count is cleared. FER: a count that cannot be cleared is dropped, because the read already ended and its findings are in hand; what it can cost is one
    /// begun read too many for a later seal retry of this ticket (a seal that fails after the read), which seals that ticket `unreadable` one read early: never a loop and never a figure nobody counted.
    private static Result<RecordFindings> ended(Path ticket, TicketId id, Result<RecordFindings> read) {
        return DurableAttempts.cleared(ticket, ATTEMPTS, uncounted(id)).fold(_ -> read, _ -> read);
    }

    /// The one `catch` of `Throwable` of the findings read, written by hand because `Result.lift` rethrows the fatal ones (`Causes.rethrowIfFatal`: an `OutOfMemoryError` is the very failure of
    /// #492), and an `Error` that leaves the seal reaches the agent's main thread, which is the JVM's exit. What the read held is garbage once its frames are gone, so the agent that catches the
    /// `Error` here has its heap back and goes on with the next ticket.
    private static Result<RecordFindings> read(FindingsSource inner, TicketId id, Option<Spec> spec) {
        try {
            return inner.findings(id, spec);
        } catch (Throwable thrown) {
            return UnitError.FindingsReadFailed.findingsReadFailed(id.value(),
                                                                   described(thrown))
                                               .result();
        }
    }

    private static Fn1<Cause, Throwable> uncounted(TicketId id) {
        return thrown -> UnitError.FindingsReadFailed.findingsReadFailed(id.value(),
                                                                         ATTEMPTS + " not counted: " + described(thrown));
    }

    private static String described(Throwable thrown) {
        return thrown.getClass()
                     .getSimpleName() + ": " + option(thrown.getMessage()).or("");
    }

    record unused() implements GuardedFindingsSource {}
}

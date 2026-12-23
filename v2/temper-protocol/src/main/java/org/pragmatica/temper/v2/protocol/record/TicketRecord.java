package org.pragmatica.temper.v2.protocol.record;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The sealed, write-once outcome of a ticket (VR1, §2 term 14): the design's `Record`, named `TicketRecord` here so it does
/// not shadow `java.lang.Record`. It holds the facts the verdict is a function of; the verdict itself is never stored in it
/// (§2 term 15). Every time is a `UtcInstant`; `submittedAt` is the controller's, `startedAt` and `endedAt` the agent's (the
/// unit's start and `ExecMainExitTimestamp`), `ingestedAt` the controller's.
///
/// `rc` is the build's own return code, a component of its own because a unit that was stopped still has one, or none
/// (design §15 FI52: `stopped(SIGKILL)` with `rc` absent or 0); `exit = exited(n)` and `rc` must agree, so the factory
/// refuses a record where they do not.
///
/// `archive` is the pointer to the agent's archive, written before the record's hash is taken (delta-log-laneclose §1.1); a refused
/// record has none (nothing ran). `findingsAbsent` says the three findings components are not the run's (C-SEAL-FINDINGS; MARKED GUESS: the wire name `findings_absent`); it is none when they
/// were read. `cause` is the one place a seal names why it is not the ordinary read of its facts (#329): a named cause, free text on the wire, none when the seal needed none. Today the agent writes the cause of a failed end read of the window when `window = unreadable` (a failed job's cgroup is gone); a later writer names its own (an exit that is a missing toolchain, for one). The verdict never reads it: it is a record for the reader, not an input of `VerdictRules`.
///
/// `memPeakBytes` and `memAnonEndBytes` (#470) are the job cgroup's `memory.peak` and its `memory.stat` `anon`, both read at the unit's end (the unit's `ExecStopPost` copies them out of the cgroup before systemd removes it). MEASURED NOTE: `memory.peak` counts page cache, so it is the cgroup's high-water charge and not the process's resident set; `anon` is the cgroup's anonymous memory when the unit ended, so the two are recorded side by side. A figure that could not be read is none (never 0), and a record written before the fields has no key and reads as none. Like `cause`, neither is an input of `VerdictRules`.
///
/// `memPinnedMaxBytes`, `memSampledSeconds` and `memOwnOomKills` (auto-sizing S1) are the sizing signal: the max over the run of the job cgroup's pinned bytes (`Pinned.pinned`), as read by the agent's sampler once a second; the seconds of the run the sampler read the cgroup; and the `oom_kill` count of the unit's own `memory.events` copy. Guarantee: the max is at most the true pinned peak (a spike between two samples is missed, never invented). A sampler that could not run gives none for all three, never 0; a record written before the fields has no key and reads as none. None of them is an input of `VerdictRules`.
public record TicketRecord(TicketId id,
                           Option<Spec> spec,
                           String host,
                           long epoch,
                           String agentVersion,
                           UtcInstant submittedAt,
                           Option<UtcInstant> startedAt,
                           Option<UtcInstant> endedAt,
                           Option<UtcInstant> ingestedAt,
                           Option<Long> diskFreeEnd,
                           Exit exit,
                           Option<Integer> rc,
                           boolean cancelRequested,
                           WindowKills window,
                           WindowDeltas deltas,
                           Counts counts,
                           ManifestResult manifest,
                           Summary summary,
                           Option<MutateBlock> mutate,
                           Option<ArchiveRef> archive,
                           Option<FindingsAbsent> findingsAbsent,
                           Option<String> cause,
                           Option<Long> memPeakBytes,
                           Option<Long> memAnonEndBytes,
                           Option<Long> memPinnedMaxBytes,
                           Option<Long> memSampledSeconds,
                           Option<Long> memOwnOomKills) {
    private static final Fn1<Cause, Exit> EXIT_AND_RC_DISAGREE = Causes.forOneValue("The exit and the build's return code disagree: %s");

    /// Every way in is checked by the type itself: the canonical constructor refuses what `ticketRecord` refuses (no exit, or
    /// an exit and an rc that disagree). A constructor has no failure channel but an exception; the JSON read turns it into a
    /// typed failure.
    public TicketRecord(TicketId id,
                        Option<Spec> spec,
                        String host,
                        long epoch,
                        String agentVersion,
                        UtcInstant submittedAt,
                        Option<UtcInstant> startedAt,
                        Option<UtcInstant> endedAt,
                        Option<UtcInstant> ingestedAt,
                        Option<Long> diskFreeEnd,
                        Exit exit,
                        Option<Integer> rc,
                        boolean cancelRequested,
                        WindowKills window,
                        WindowDeltas deltas,
                        Counts counts,
                        ManifestResult manifest,
                        Summary summary,
                        Option<MutateBlock> mutate,
                        Option<ArchiveRef> archive,
                        Option<FindingsAbsent> findingsAbsent,
                        Option<String> cause,
                        Option<Long> memPeakBytes,
                        Option<Long> memAnonEndBytes,
                        Option<Long> memPinnedMaxBytes,
                        Option<Long> memSampledSeconds,
                        Option<Long> memOwnOomKills) {
        exit = checked(exit, rc).unwrap();
        this.id = id;
        this.spec = spec;
        this.host = host;
        this.epoch = epoch;
        this.agentVersion = agentVersion;
        this.submittedAt = submittedAt;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        this.ingestedAt = ingestedAt;
        this.diskFreeEnd = diskFreeEnd;
        this.exit = exit;
        this.rc = rc;
        this.cancelRequested = cancelRequested;
        this.window = window;
        this.deltas = deltas;
        this.counts = counts;
        this.manifest = manifest;
        this.summary = summary;
        this.mutate = mutate;
        this.archive = archive;
        this.findingsAbsent = findingsAbsent;
        this.cause = cause;
        this.memPeakBytes = memPeakBytes;
        this.memAnonEndBytes = memAnonEndBytes;
        this.memPinnedMaxBytes = memPinnedMaxBytes;
        this.memSampledSeconds = memSampledSeconds;
        this.memOwnOomKills = memOwnOomKills;
        Components.nonNull(this);
    }

    public static Result<TicketRecord> ticketRecord(TicketId id,
                                                    Option<Spec> spec,
                                                    String host,
                                                    long epoch,
                                                    String agentVersion,
                                                    UtcInstant submittedAt,
                                                    Option<UtcInstant> startedAt,
                                                    Option<UtcInstant> endedAt,
                                                    Option<UtcInstant> ingestedAt,
                                                    Option<Long> diskFreeEnd,
                                                    Exit exit,
                                                    Option<Integer> rc,
                                                    boolean cancelRequested,
                                                    WindowKills window,
                                                    WindowDeltas deltas,
                                                    Counts counts,
                                                    ManifestResult manifest,
                                                    Summary summary,
                                                    Option<MutateBlock> mutate,
                                                    Option<ArchiveRef> archive,
                                                    Option<FindingsAbsent> findingsAbsent,
                                                    Option<String> cause,
                                                    Option<Long> memPeakBytes,
                                                    Option<Long> memAnonEndBytes,
                                                    Option<Long> memPinnedMaxBytes,
                                                    Option<Long> memSampledSeconds,
                                                    Option<Long> memOwnOomKills) {
        return checked(exit, rc).map(agreed -> new TicketRecord(id,
                                                                spec,
                                                                host,
                                                                epoch,
                                                                agentVersion,
                                                                submittedAt,
                                                                startedAt,
                                                                endedAt,
                                                                ingestedAt,
                                                                diskFreeEnd,
                                                                agreed,
                                                                rc,
                                                                cancelRequested,
                                                                window,
                                                                deltas,
                                                                counts,
                                                                manifest,
                                                                summary,
                                                                mutate,
                                                                archive,
                                                                findingsAbsent,
                                                                cause,
                                                                memPeakBytes,
                                                                memAnonEndBytes,
                                                                memPinnedMaxBytes,
                                                                memSampledSeconds,
                                                                memOwnOomKills));
    }

    /// A submit that VR4 refused is a record like any other (VR7: every exit seals): `exit = refused(reason)`, no spec, no
    /// times but `submittedAt`, nothing ran.
    public static TicketRecord refused(TicketId id,
                                       SpecError.Refused refusal,
                                       String agentVersion,
                                       UtcInstant submittedAt) {
        return new TicketRecord(id,
                                none(),
                                "",
                                0,
                                agentVersion,
                                submittedAt,
                                none(),
                                none(),
                                none(),
                                none(),
                                Exit.Refused.refused(refusal.reason()),
                                none(),
                                false,
                                WindowKills.NONE,
                                WindowDeltas.quiet(),
                                Counts.none(),
                                ManifestResult.unspecified(),
                                Summary.empty(),
                                none(),
                                none(),
                                none(),
                                none(),
                                none(),
                                none(),
                                none(),
                                none(),
                                none());
    }

    /// This record as the ticket's row reads it: a cancel the row holds counts although the agent sealed before it heard of it (#563). The stored bytes and their hash stay the agent's.
    public TicketRecord cancelledWhen(boolean askedOnRow) {
        return askedOnRow && !cancelRequested
               ? new TicketRecord(id,
                                  spec,
                                  host,
                                  epoch,
                                  agentVersion,
                                  submittedAt,
                                  startedAt,
                                  endedAt,
                                  ingestedAt,
                                  diskFreeEnd,
                                  exit,
                                  rc,
                                  true,
                                  window,
                                  deltas,
                                  counts,
                                  manifest,
                                  summary,
                                  mutate,
                                  archive,
                                  findingsAbsent,
                                  cause,
                                  memPeakBytes,
                                  memAnonEndBytes,
                                  memPinnedMaxBytes,
                                  memSampledSeconds,
                                  memOwnOomKills)
               : this;
    }

    public boolean exitedZero() {
        return exit.exitedZero();
    }

    /// The findings are absent and the spec expected them (`Spec.expectsFindings`): the one condition under which an `exited(0)` is not a pass.
    public boolean lacksRequiredFindings() {
        return findingsAbsent.isPresent() && Spec.expectsFindings(spec);
    }

    public boolean rcIsZero() {
        return rc.map(code -> code == 0)
                 .or(false);
    }

    public boolean rcIsNonZero() {
        return rc.map(code -> code != 0)
                 .or(false);
    }

    private static Result<Exit> checked(Exit exit, Option<Integer> rc) {
        return Verify.ensure(exit, Verify.Is::notNull, EXIT_AND_RC_DISAGREE).filter(EXIT_AND_RC_DISAGREE,
                                                                                    candidate -> agrees(candidate, rc));
    }

    private static boolean agrees(Exit exit, Option<Integer> rc) {
        return switch (exit) {
            case Exit.Exited exited -> rc.equals(some(exited.rc()));
            case Exit.Oom _, Exit.Timeout _, Exit.Stopped _, Exit.Refused _, Exit.Lost _ -> true;
        };
    }

    /// The refusal reason of this record's exit, when it was refused.
    public Option<RefusalReason> refusal() {
        return exit instanceof Exit.Refused refused
               ? some(refused.reason())
               : none();
    }
}

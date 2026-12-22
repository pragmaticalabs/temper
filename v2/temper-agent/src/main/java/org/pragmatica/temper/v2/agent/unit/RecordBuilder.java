package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The record's typed builder. It holds the job book's fields (who ran it, where, under which epoch and agent, when it was
/// submitted, whether a cancel was requested) and takes the unit's own facts (`SealFacts`) in `record`: the exit, its `rc`, the unit's
/// start and end, the window, and the run's findings (`RecordFindings`: the test counts, the manifest result and the summary, VR1-VR3)
/// in `record`; none of those has a default here, so a record is never built on a made-up zero. The mutate block (VR6, §8) is the findings' (C-MUTATE-WIRE-2: `ReportFindings` reads the rows the driver sealed); the archive's pointer is the one the seal gives (the archive is built before the record, so the
/// pointer is in the bytes the record's hash covers). MARKED GUESS: `diskFreeEnd` stays none, because the workspace path it is read
/// from is the job book's.
public record RecordBuilder(TicketId id,
                            String host,
                            long epoch,
                            String agentVersion,
                            UtcInstant submittedAt,
                            Option<Spec> spec,
                            boolean cancelRequested) {
    public RecordBuilder(TicketId id,
                         String host,
                         long epoch,
                         String agentVersion,
                         UtcInstant submittedAt,
                         Option<Spec> spec,
                         boolean cancelRequested) {
        this.id = id;
        this.host = host;
        this.epoch = epoch;
        this.agentVersion = agentVersion;
        this.submittedAt = submittedAt;
        this.spec = spec;
        this.cancelRequested = cancelRequested;
        Components.nonNull(this);
    }

    public static RecordBuilder recordBuilder(TicketId id,
                                              String host,
                                              long epoch,
                                              String agentVersion,
                                              UtcInstant submittedAt,
                                              Option<Spec> spec,
                                              boolean cancelRequested) {
        return new RecordBuilder(id, host, epoch, agentVersion, submittedAt, spec, cancelRequested);
    }

    /// The record of a unit that ended with these facts. `rc` is the build's own return code: the one an `exited` exit carries,
    /// and none for every other exit (a stopped unit has none worth recording, FI52).
    /// Its `cause` is ordered here and nowhere else (CTO 2026-12-12, the second window-read defect): the job's own outcome first (`jobCause`, the named cause `FindingsSource.cause` gives, else the exit's own words),
    /// then the window's `window unreadable: <reason>` when the end read failed because the unit's cgroup was gone. A window fact never replaces the job's cause: the record of a failed build says `job exited rc 6`
    /// before it says anything of `memory.events`. A readable window adds nothing, and a job that ended cleanly with a readable window has no cause. Pinned by `JobCauseComesFirstTest`.
    public Result<TicketRecord> record(SealFacts facts,
                                       RecordFindings findings,
                                       Option<ArchiveRef> archive,
                                       Option<String> jobCause) {
        return TicketRecord.ticketRecord(id,
                                         spec,
                                         host,
                                         epoch,
                                         agentVersion,
                                         submittedAt,
                                         facts.startedAt(),
                                         facts.endedAt(),
                                         none(),
                                         none(),
                                         facts.exit(),
                                         rcOf(facts.exit()),
                                         cancelRequested,
                                         facts.window().kills(),
                                         facts.window().deltas(),
                                         findings.counts(),
                                         findings.manifest(),
                                         findings.summary(),
                                         findings.mutate(),
                                         archive,
                                         findings.absence(),
                                         joined(jobCause,
                                                facts.exit(),
                                                facts.window().unreadable()),
                                         facts.memory().peakBytes(),
                                         facts.memory().anonEndBytes(),
                                         facts.memory().pinnedMaxBytes(),
                                         facts.memory().sampledSeconds(),
                                         facts.memory().ownOomKills());
    }

    private static Option<String> joined(Option<String> jobCause, Exit exit, Option<String> windowRead) {
        return windowRead.map(reason -> jobCause.or(() -> outcome(exit)) + "; window unreadable: " + reason)
                         .orElse(() -> jobCause);
    }

    /// The job's own outcome in words, for the record whose window could not be read.
    private static String outcome(Exit exit) {
        return switch (exit) {
            case Exit.Exited exited -> CauseTable.jobExited(exited.rc());
            case Exit.Oom _ -> "job oom";
            case Exit.Timeout _ -> "job timeout";
            case Exit.Stopped stopped -> "job stopped " + stopped.signal();
            case Exit.Refused _ -> "job refused";
            case Exit.Lost _ -> "job lost";
        };
    }

    private static Option<Integer> rcOf(Exit exit) {
        return exit instanceof Exit.Exited exited
               ? some(exited.rc())
               : none();
    }
}

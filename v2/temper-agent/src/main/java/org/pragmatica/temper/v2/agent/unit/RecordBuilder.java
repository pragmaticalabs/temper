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
    public Result<TicketRecord> record(SealFacts facts, RecordFindings findings, Option<ArchiveRef> archive) {
        return record(facts, findings, archive, none());
    }

    /// The same record whose `cause` also names `jobCause` (the job's own named cause, `FindingsSource.cause`): after the window's, when the window read failed too.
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
                                                facts.window().unreadable()));
    }

    private static Option<String> joined(Option<String> first, Option<String> second) {
        return first.map(one -> second.map(two -> one + "; " + two)
                                      .or(one))
                    .orElse(() -> second);
    }

    private static Option<Integer> rcOf(Exit exit) {
        return exit instanceof Exit.Exited exited
               ? some(exited.rc())
               : none();
    }
}

package org.pragmatica.temper.v2.agent.unit;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.report.ReportUnreadable;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.JobMemory;
import org.pragmatica.temper.v2.agent.window.SealWindow;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef;
import org.pragmatica.temper.v2.protocol.record.ArchiveRef.Cut;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.Summary;
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Seal, then release (D801-802): one read of the unit (under `manager`, the user manager of the job uid that started it), the exit by `ExitTable`, the end read of the window (IK, through `SealWindow`: the baseline is the run's own `grant.json`'s), the record built
/// from those and the run's findings (`FindingsSource`: counts, manifest result, summary; a source that has none, or a unit that never ran, gives
/// absent findings with their reason, never a made-up zero and never a failed seal, C-SEAL-FINDINGS) and carrying the pointer of its archive (`ArchiveStore`: assembled before the record, kept before it
/// is written) and serialised ONCE (`RecordCodec`), written by `RecordWriter` (fsync, then link, once, then the directory sync, then
/// the durable marker), and only then the unit stopped through the `UnitStop` seam, whose identity check is WP3's. A ticket whose
/// record is durable is never sealed again and nothing is read, written or stopped for it (IB4); a stop is never issued for a
/// ticket whose record is not durable (`release`). "Sealed" is never derived from `record.json` existing (C-V211E): the result has
/// a `Sealed` value only after the file force AND the directory sync succeeded.
///
/// A lost exit (a unit that is not loaded, or that failed before its main process ran: no start, no exit, no cgroup) seals
/// terminal and reads no end window: MARKED GUESS: its window is `none` with quiet deltas, because its own cgroups are gone or were
/// never made and the end read would fail on every attempt (F2).
///
/// A write that fails AFTER the record is linked (the sibling's unlink, the directory sync) fails the seal and issues no stop: the
/// record is published but not proven durable, so the ticket is not sealed, is not listed by the poll and its unit keeps running.
/// The retry of `seal` writes no second record: it forces the existing file and syncs the directory again (a sync that failed is not
/// assumed retryable by looking), marks the record durable, and only then stops the unit and reports `Sealed`. After a crash the
/// same retry applies to the record left behind. MARKED GUESS: WP9's poll calls `seal` again for a ticket whose unit has ended and
/// whose record is not durable. A record that is durable but whose stop failed is released by `release(id)` alone. `reset-failed`
/// (D801) belongs to the stop seam's implementation, not to this class.
public record Sealer(CommandRunner runner,
                     UnitManager manager,
                     SealWindow window,
                     TicketStore tickets,
                     RecordCodec codec,
                     RecordWriter writer,
                     UnitStop stop,
                     UnitSettle settle,
                     FindingsSource findings,
                     ArchiveStore archives,
                     UnitIdentities identities,
                     ExitFacts facts) {
    private static final String UNREADABLE = "unreadable";

    public Sealer(CommandRunner runner,
                  UnitManager manager,
                  SealWindow window,
                  TicketStore tickets,
                  RecordCodec codec,
                  RecordWriter writer,
                  UnitStop stop,
                  UnitSettle settle,
                  FindingsSource findings,
                  ArchiveStore archives,
                  UnitIdentities identities,
                  ExitFacts facts) {
        this.runner = runner;
        this.manager = manager;
        this.window = window;
        this.tickets = tickets;
        this.codec = codec;
        this.writer = writer;
        this.stop = stop;
        this.settle = settle;
        this.findings = findings;
        this.archives = archives;
        this.identities = identities;
        this.facts = facts;
        Components.nonNull(this);
    }

    public static Sealer sealer(CommandRunner runner,
                                UnitManager manager,
                                SealWindow window,
                                TicketStore tickets,
                                RecordCodec codec,
                                RecordWriter writer,
                                UnitStop stop,
                                UnitSettle settle,
                                FindingsSource findings,
                                ArchiveStore archives,
                                UnitIdentities identities,
                                ExitFacts facts) {
        return new Sealer(runner,
                          manager,
                          window,
                          tickets,
                          codec,
                          writer,
                          stop,
                          settle,
                          findings,
                          archives,
                          identities,
                          facts);
    }

    /// Seals the ticket's ended unit and releases it. The result names the ticket and the hash of the bytes written.
    public Result<Sealed> seal(SealJob job) {
        var id = job.builder().id();

        return refuseSealed(id).flatMap(free -> tickets.recorded(id))
                           .flatMap(recorded -> recorded
                                                ? confirmed(job)
                                                : fresh(job));
    }

    /// Stops the ticket's unit, only when the ticket's record is durable.
    public Result<Unit> release(TicketId id) {
        return tickets.sealed(id)
                      .flatMap(sealed -> sealed
                                         ? stop.stop(id)
                                         : UnitError.NotSealed.notSealed(id.value()).result());
    }

    private Result<Unit> refuseSealed(TicketId id) {
        return tickets.sealed(id)
                      .flatMap(sealed -> sealed
                                         ? UnitError.AlreadySealed.alreadySealed(id.value()).result()
                                         : success(unit()));
    }

    private Result<Sealed> fresh(SealJob job) {
        var id = job.builder().id();

        return UnitStatus.read(runner,
                               manager,
                               UnitStatus.unitName(id.value()))
                         .flatMap(status -> grounded(job, status))
                         .flatMap(this::sealed);
    }

    private Result<Sealed> sealed(Grounded grounded) {
        return factsOf(grounded.job(), grounded.status()).flatMap(facts -> archived(grounded.job(), facts));
    }

    /// The job and the status the seal goes on with: the unit's own, or the exit facts that stand in for a unit the seal's own stop collected, or a job that is lost because the facts are not the unit's.
    private record Grounded(SealJob job, UnitStatus status) {}

    /// C-398c. A unit parked in `active`/`exited` is about to be stopped by the seal (`UnitSettle`), and the stop collects it (`CollectMode=inactive`): its exit facts are written, durably and once, BEFORE that stop. A retry that finds the unit gone reads them back, but only when
    /// their `InvocationID` is the one recorded at start; facts of any other invocation seal the ticket lost, with `ExitFacts.FACTS_MISMATCH` as the reason, never borrowed. A ticket whose unit never ran has no facts. A unit that is still running writes none (a write
    /// is once-only, and a running unit has no exit yet).
    private Result<Grounded> grounded(SealJob job, UnitStatus status) {
        return job.unrun()
                  .isPresent()
               ? success(new Grounded(job, status))
               : switch (status) {
            case NotLoaded gone -> retried(job, gone);
            case Loaded loaded -> parked(loaded)
                                  ? written(job, loaded)
                                  : success(new Grounded(job, loaded));
        };
    }

    private static boolean parked(Loaded loaded) {
        return "active".equals(loaded.activeState()) && "exited".equals(loaded.subState());
    }

    private Result<Grounded> written(SealJob job, Loaded loaded) {
        var id = job.builder().id();

        return facts.find(id)
                    .flatMap(found -> found.map(earlier -> earlier.invocationId()
                                                                  .equals(loaded.invocationId())
                                                           ? success(new Grounded(job, loaded))
                                                           : mismatched(job, earlier))
                                           .or(() -> facts.record(id, loaded)
                                                          .map(done -> new Grounded(job, loaded))));
    }

    private Result<Grounded> retried(SealJob job, NotLoaded gone) {
        var id = job.builder().id();

        return facts.find(id)
                    .flatMap(found -> found.map(earlier -> identified(job, earlier))
                                           .or(() -> success(new Grounded(job, gone))));
    }

    private Result<Grounded> identified(SealJob job, Loaded earlier) {
        return identities.find(job.builder().id())
                         .flatMap(recorded -> recorded.filter(identity -> identity.name()
                                                                                  .equals(earlier.unit()) && identity.invocationId()
                                                                                                                     .equals(earlier.invocationId()))
                                                      .isPresent()
                                              ? success(new Grounded(job, earlier))
                                              : mismatched(job, earlier));
    }

    private static Result<Grounded> mismatched(SealJob job, Loaded earlier) {
        return success(new Grounded(job.factsMismatch(ExitFacts.Mismatch.mismatch(earlier.unit(),
                                                                                  "invocation " + earlier.invocationId())),
                                    new NotLoaded(earlier.unit(), "exit-facts-mismatch")));
    }

    /// The archive is assembled first, so the record carries its pointer before the record's hash is taken; it is kept before the
    /// record is written, so a sealed record never exists without its archive.
    private Result<Sealed> archived(SealJob job, SealFacts facts) {
        return archives.assemble(job.builder().id())
                       .fold(cause -> cause instanceof UnitError.ArchiveAbandoned
                                      ? abandoned(job, facts, cause)
                                      : cause.<Sealed> result(),
                             archive -> sealedWith(job, facts, archive));
    }

    /// An archive that failed twice (C-378) is not tried a third time: the ticket is sealed `LOST(archive-failed)`, as a unit that never ran (no window, no findings, the cause as the reason), with the archive of no parts.
    private Result<Sealed> abandoned(SealJob job, SealFacts facts, Cause cause) {
        var lost = job.archiveFailed(cause);

        return archives.abandoned(job.builder().id())
                       .flatMap(archive -> sealedWith(lost,
                                                      SealFacts.sealFacts(lost.unrun().or(facts.exit()),
                                                                          facts.startedAt(),
                                                                          facts.endedAt(),
                                                                          Window.window(WindowKills.NONE,
                                                                                        WindowDeltas.quiet()),
                                                                          facts.memory()),
                                                      archive));
    }

    private Result<Sealed> sealedWith(SealJob job, SealFacts facts, Archive archive) {
        return assembled(job, facts, archive).flatMap(codec::encode)
                        .flatMap(bytes -> kept(job, archive, bytes));
    }

    private Result<Sealed> kept(SealJob job, Archive archive, RecordBytes bytes) {
        return archives.keep(job.builder().id(),
                             archive)
                       .flatMap(kept -> written(job, bytes));
    }

    private Result<TicketRecord> assembled(SealJob job, SealFacts facts, Archive archive) {
        return job.builder()
                  .record(facts,
                          findingsOf(job, facts).withReportsCut(reportsCut(archive)),
                          Option.some(archive.ref()),
                          neverRan(facts.exit())
                          ? Option.none()
                          : findings.cause(job.builder().id(),
                                           job.builder().spec(),
                                           facts.exit()));
    }

    /// The bytes of `reports.xml` the archive's bound took (the record's `archive.cuts` names them by member): the summary says so too, so a reader of the summary alone knows its failure list may be short of what the run wrote.
    private static long reportsCut(Archive archive) {
        return archive.ref()
                      .cuts()
                      .map(cuts -> cuts.stream()
                                       .filter(cut -> ArchiveRef.REPORTS.equals(cut.member()))
                                       .mapToLong(Cut::bytes)
                                       .sum())
                      .or(0L);
    }

    /// C-SEAL-FINDINGS: the seal always reaches a record, so the findings are `read` or `absent` and never a failure. A lost or never-started
    /// unit has `no run` to read and the source is not asked. C-SEAL-FINDINGS-A: a unit whose spec expects none (`Spec.expectsFindings`, the one
    /// rule; here its first reader, `VerdictRules` through `TicketRecord.lacksRequiredFindings` the second) seals `not expected` and the source is
    /// not asked either: reports are written only by a test goal, so there is nothing to read, and a read of the source would make its failure
    /// the record's. FER (degrade forward) for the rest: a failure of the source (reports that cannot be read, a manifest nobody computed)
    /// is `unreadable: <cause>`, and the seal goes on with the empty figures and the reason in the record. What this earns: a record is durable and
    /// listed in `sealed[]` whatever the reports did, and `VerdictRules` rule 10 keeps an `exited(0)` without the findings its spec expects from
    /// being a PASS. Pinned by `SealWithoutFindingsTest`.
    private RecordFindings findingsOf(SealJob job, SealFacts facts) {
        return neverRan(facts.exit())
               ? RecordFindings.absent(noRun(job))
               : expected(job.builder());
    }

    /// The reason a job that never ran carries: `no run`, and the cause that is known (a failed preparation: the `SourceError`) after it, cut to the reason's bound, so the cause is in the record and not only in a local alarm.
    private static FindingsAbsent noRun(SealJob job) {
        return job.because()
                  .map(cause -> FindingsAbsent.findingsAbsent("no run: " + cause.message()).fold(failure -> FindingsAbsent.noRun(),
                                                                                                 absent -> absent))
                  .or(FindingsAbsent.noRun());
    }

    /// An exit that says the unit never ran: `lost`, or `refused` (the source of a job that could not be prepared, `PrepareExits`).
    private static boolean neverRan(Exit exit) {
        return exit instanceof Lost || exit instanceof Exit.Refused;
    }

    private RecordFindings expected(RecordBuilder builder) {
        return Spec.expectsFindings(builder.spec())
               ? findings.findings(builder.id(),
                                   builder.spec())
                         .fold(Sealer::absentBecause, found -> found)
               : RecordFindings.absent(FindingsAbsent.notExpected());
    }

    /// A report file that could not be read or parsed is an `unreadable` row in the summary, named by its path (C-V279-R1 item 4): the counts stay empty, never a zero for the file, and the reason is the record's `findings_absent`.
    private static RecordFindings absentBecause(Cause cause) {
        return RecordFindings.absent(FindingsAbsent.unreadable(cause.message()),
                                     Summary.summary(List.of(),
                                                     "",
                                                     unreadableFile(cause).map(file -> ModuleCount.moduleCount(file,
                                                                                                               UNREADABLE,
                                                                                                               0,
                                                                                                               0,
                                                                                                               0))
                                                                   .stream()
                                                                   .toList(),
                                                     List.of()));
    }

    /// The report file a failed read names, by the type of the cause (`ReportUnreadable`, alone or inside nested composites).
    private static Option<String> unreadableFile(Cause cause) {
        return leaves(cause).filter(ReportUnreadable.class::isInstance)
                     .map(ReportUnreadable.class::cast)
                     .map(ReportUnreadable::file)
                     .findFirst()
                     .map(Option::some)
                     .orElseGet(Option::none);
    }

    /// The causes that are no composite: a composite's `stream()` gives its parts one level down, and `allOf` nests (a report, then its tree, then the trees), so a part that is not the cause itself is read again.
    private static Stream<Cause> leaves(Cause cause) {
        var parts = cause.stream().toList();

        return parts.size() == 1 && parts.getFirst() == cause
               ? Stream.of(cause)
               : parts.stream()
                      .flatMap(part -> leaves(part));
    }

    /// The record is there and not durable: the same bytes are forced and the directory synced again, then marked, then released.
    private Result<Sealed> confirmed(SealJob job) {
        var id = job.builder().id();

        return writer.confirm(id)
                     .flatMap(hash -> released(job, hash));
    }

    private Result<Sealed> released(SealJob job, String hash) {
        var id = job.builder().id();

        return releasedUnit(job).map(released -> Sealed.sealed(id, hash));
    }

    private Result<Sealed> written(SealJob job, RecordBytes bytes) {
        var id = job.builder().id();

        return writer.write(id, bytes)
                     .flatMap(wrote -> releasedUnit(job))
                     .map(released -> Sealed.sealed(id,
                                                    bytes.hash()));
    }

    /// A ticket whose unit never started has no unit to stop (`IdentityStop` would refuse it: no recorded identity); every other seal releases.
    private Result<Unit> releasedUnit(SealJob job) {
        return job.unrun()
                  .isPresent()
               ? success(unit())
               : release(job.builder().id());
    }

    private Result<SealFacts> factsOf(SealJob job, UnitStatus status) {
        return exitOf(job, status).flatMap(exit -> closed(job, status, exit));
    }

    private static Result<Exit> exitOf(SealJob job, UnitStatus status) {
        return job.unrun()
                  .map(Result::success)
                  .or(() -> ExitTable.exit(status));
    }

    private Result<SealFacts> closed(SealJob job, UnitStatus status, Exit exit) {
        return window(job, status, exit).map(window -> SealFacts.sealFacts(exit,
                                                                           startedAt(status),
                                                                           endedAt(status),
                                                                           window,
                                                                           memory(job, exit)));
    }

    /// #470: the job cgroup's end readings come from the copies the unit's own stop step left, so the unit has settled by here (`read` settled it, or the window never needed it); a unit that never ran left none and none is claimed.
    /// A figure that cannot be read is absent in the record (`JobMemory`: FER, never a zero).
    private JobMemory memory(SealJob job, Exit exit) {
        return neverRan(exit)
               ? JobMemory.absent()
               : window.memoryAtSeal(job.builder().id());
    }

    private Result<Window> window(SealJob job, UnitStatus status, Exit exit) {
        return neverRan(exit)
               ? success(Window.window(WindowKills.NONE, WindowDeltas.quiet()))
               : read(job, status, exit);
    }

    /// #329, FER (degrade forward): a failed job's unit stays loaded but its own cgroup is gone, so the end read of the window fails on every poll and the ticket
    /// never leaves RUNNING. The failed read is absorbed as `unreadable` (`Window.unreadable`), for every exit: the record is terminal, carries the exit it was given and
    /// the cause of the read (`cause`), and the window claims nothing (never a made-up zero: `VerdictRules` reads `oom` with an `unreadable` window as lost, never
    /// as the run's own limit, and a run that exited by itself keeps its own outcome whatever the window says, `WindowTable`). What this earns: a record for every ended job whatever
    /// its counters did. Pinned by `TicketTerminalTableTest`.
    ///
    /// The one failure that is NOT absorbed is `OwnSnapshot.Pending` (I-W1): the unit's copy of its own counters cannot be there yet (the unit has not reached its end state, `UnitSettle`), so there is no window to read and the seal is not made; it
    /// goes back to the sweep, which asks again on the next poll. Past the hang guard the same step is `UnitSettle.NotSettled` and the window is `unreadable` with that cause; a copy missing after the end state is `OwnSnapshot.COPY_MISSING`.
    private Result<Window> read(SealJob job, UnitStatus status, Exit exit) {
        return settle.settled(job.builder().id(),
                              status)
                     .flatMap(settled -> window.atSeal(job.builder().id(),
                                                       job.isolated(),
                                                       exit))
                     .fold(Sealer::absorbed,
                           closed -> success(closed));
    }

    private static Result<Window> absorbed(Cause cause) {
        return cause instanceof OwnSnapshot.Pending
               ? cause.<Window> result()
               : success(Window.unreadable(cause));
    }

    private static Option<UtcInstant> startedAt(UnitStatus status) {
        return switch (status) {
            case NotLoaded _ -> none();
            case Loaded loaded -> loaded.execMainStart();
        };
    }

    private static Option<UtcInstant> endedAt(UnitStatus status) {
        return switch (status) {
            case NotLoaded _ -> none();
            case Loaded loaded -> loaded.execMainExit();
        };
    }
}

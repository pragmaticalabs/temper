package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.RecordBytes;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.Loaded;
import org.pragmatica.temper.v2.agent.unit.UnitStatus.NotLoaded;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Seal, then release (D801-802): one read of the unit, the exit by `ExitTable`, the end read of the window (IK), the record built
/// from those and the run's findings (`FindingsSource`: counts, manifest result, summary; a source that has none fails the seal, so no
/// record carries a made-up zero) and carrying the pointer of its archive (`ArchiveStore`: assembled before the record, kept before it is written) and serialised ONCE (`RecordCodec`), written by `RecordWriter` (fsync, then rename, once), and only then the unit
/// stopped through the `UnitStop` seam, whose identity check is WP3's. A ticket that already has its record is never sealed again
/// and nothing is read, written or stopped for it (IB4); a stop is never issued for a ticket without a record (`release`). A unit
/// that is not loaded seals `lost(unit-vanished)`; MARKED GUESS: its window is `none` with quiet deltas, because its own cgroups
/// are gone and the end read would fail. `reset-failed` (D801) belongs to the stop seam's implementation, not to this class.
public record Sealer(CommandRunner runner,
                     WindowReader windows,
                     TicketStore tickets,
                     RecordCodec codec,
                     RecordWriter writer,
                     UnitStop stop,
                     FindingsSource findings,
                     ArchiveStore archives) {
    public Sealer(CommandRunner runner,
                  WindowReader windows,
                  TicketStore tickets,
                  RecordCodec codec,
                  RecordWriter writer,
                  UnitStop stop,
                  FindingsSource findings,
                  ArchiveStore archives) {
        this.runner = runner;
        this.windows = windows;
        this.tickets = tickets;
        this.codec = codec;
        this.writer = writer;
        this.stop = stop;
        this.findings = findings;
        this.archives = archives;
        Components.nonNull(this);
    }

    public static Sealer sealer(CommandRunner runner,
                                WindowReader windows,
                                TicketStore tickets,
                                RecordCodec codec,
                                RecordWriter writer,
                                UnitStop stop,
                                FindingsSource findings,
                                ArchiveStore archives) {
        return new Sealer(runner, windows, tickets, codec, writer, stop, findings, archives);
    }

    /// Seals the ticket's ended unit and releases it. The result names the ticket and the hash of the bytes written.
    public Result<Sealed> seal(SealJob job) {
        var id = job.builder().id();

        return refuseSealed(id).flatMap(free -> UnitStatus.read(runner,
                                                                UnitArgv.unitName(id.value())))
                           .flatMap(status -> factsOf(job, status))
                           .flatMap(facts -> archived(job, facts));
    }

    /// Stops the ticket's unit, only when the ticket has its record.
    public Result<Unit> release(TicketId id) {
        return tickets.sealed(id)
                      .flatMap(sealed -> sealed
                                         ? stop.stop(id)
                                         : UnitError.NotSealed.notSealed(id.value()).result());
    }

    /// The archive is assembled first, so the record carries its pointer before the record's hash is taken; it is kept before the
    /// record is written, so a sealed record never exists without its archive.
    private Result<Sealed> archived(SealJob job, SealFacts facts) {
        return archives.assemble(job.builder().id())
                       .flatMap(archive -> sealedWith(job, facts, archive));
    }

    private Result<Sealed> sealedWith(SealJob job, SealFacts facts, Archive archive) {
        return assembled(job, facts, archive).flatMap(codec::encode)
                        .flatMap(bytes -> kept(job.builder().id(),
                                               archive,
                                               bytes));
    }

    private Result<Sealed> kept(TicketId id, Archive archive, RecordBytes bytes) {
        return archives.keep(id, archive)
                       .flatMap(kept -> written(id, bytes));
    }

    private Result<TicketRecord> assembled(SealJob job, SealFacts facts, Archive archive) {
        return findings.findings(job.builder().id())
                       .flatMap(found -> job.builder()
                                            .record(facts,
                                                    found,
                                                    Option.some(archive.ref())));
    }

    private Result<Unit> refuseSealed(TicketId id) {
        return tickets.sealed(id)
                      .flatMap(sealed -> sealed
                                         ? UnitError.AlreadySealed.alreadySealed(id.value()).result()
                                         : success(unit()));
    }

    private Result<Sealed> written(TicketId id, RecordBytes bytes) {
        return writer.write(id, bytes)
                     .flatMap(wrote -> release(id))
                     .map(released -> Sealed.sealed(id,
                                                    bytes.hash()));
    }

    private Result<SealFacts> factsOf(SealJob job, UnitStatus status) {
        return ExitTable.exit(status).flatMap(exit -> closed(job, status, exit));
    }

    private Result<SealFacts> closed(SealJob job, UnitStatus status, Exit exit) {
        return window(job, status, exit).map(window -> SealFacts.sealFacts(exit,
                                                                           startedAt(status),
                                                                           endedAt(status),
                                                                           window));
    }

    private Result<Window> window(SealJob job, UnitStatus status, Exit exit) {
        return switch (status) {
            case NotLoaded _ -> success(Window.window(WindowKills.NONE, WindowDeltas.quiet()));
            case Loaded _ -> windows.close(job.baseline(), job.own(), exit);
        };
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

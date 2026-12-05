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
import org.pragmatica.temper.v2.protocol.record.Exit.Lost;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Seal, then release (D801-802): one read of the unit, the exit by `ExitTable`, the end read of the window (IK), the record built
/// from those and serialised ONCE (`RecordCodec`), written by `RecordWriter` (fsync, then link, once), and only then the unit
/// stopped through the `UnitStop` seam, whose identity check is WP3's. A ticket that already has its record is never sealed again
/// and nothing is read, written or stopped for it (IB4); a stop is never issued for a ticket without a record (`release`).
///
/// A lost exit (a unit that is not loaded, or that failed before its main process ran: no start, no exit, no cgroup) seals
/// terminal and reads no end window: MARKED GUESS: its window is `none` with quiet deltas, because its own cgroups are gone or were
/// never made and the end read would fail on every attempt (F2).
///
/// A write that fails AFTER the record is linked (the sibling's unlink, the directory sync) fails the seal and issues no stop: the
/// record is published but not proven durable. The retry of `seal` is refused (`AlreadySealed`) and writes nothing; the way out is
/// `release(id)`, which stops the unit of a sealed ticket. MARKED GUESS: that call belongs to WP9's poll, for every sealed ticket
/// whose unit is still loaded. `reset-failed` (D801) belongs to the stop seam's implementation, not to this class.
public record Sealer(CommandRunner runner,
                     WindowReader windows,
                     TicketStore tickets,
                     RecordCodec codec,
                     RecordWriter writer,
                     UnitStop stop) {
    public Sealer(CommandRunner runner,
                  WindowReader windows,
                  TicketStore tickets,
                  RecordCodec codec,
                  RecordWriter writer,
                  UnitStop stop) {
        this.runner = runner;
        this.windows = windows;
        this.tickets = tickets;
        this.codec = codec;
        this.writer = writer;
        this.stop = stop;
        Components.nonNull(this);
    }

    public static Sealer sealer(CommandRunner runner,
                                WindowReader windows,
                                TicketStore tickets,
                                RecordCodec codec,
                                RecordWriter writer,
                                UnitStop stop) {
        return new Sealer(runner, windows, tickets, codec, writer, stop);
    }

    /// Seals the ticket's ended unit and releases it. The result names the ticket and the hash of the bytes written.
    public Result<Sealed> seal(SealJob job) {
        var id = job.builder().id();

        return refuseSealed(id).flatMap(free -> UnitStatus.read(runner,
                                                                UnitStatus.unitName(id.value())))
                           .flatMap(status -> factsOf(job, status))
                           .flatMap(job.builder()::record)
                           .flatMap(codec::encode)
                           .flatMap(bytes -> written(id, bytes));
    }

    /// Stops the ticket's unit, only when the ticket has its record.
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
        return window(job, exit).map(window -> SealFacts.sealFacts(exit, startedAt(status), endedAt(status), window));
    }

    private Result<Window> window(SealJob job, Exit exit) {
        return exit instanceof Lost
               ? success(Window.window(WindowKills.NONE, WindowDeltas.quiet()))
               : windows.close(job.baseline(), job.own(), exit);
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

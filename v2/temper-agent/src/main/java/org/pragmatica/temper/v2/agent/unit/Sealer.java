package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.book.RecordCodec;
import org.pragmatica.temper.v2.agent.book.RecordWriter;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Sealed;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// Seal, then release (D801). STUB: red-first.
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

    public Result<Sealed> seal(SealJob job) {
        return UnitError.Unknown.unknown("stub").result();
    }

    public Result<Unit> release(TicketId id) {
        return UnitError.Unknown.unknown("stub").result();
    }
}

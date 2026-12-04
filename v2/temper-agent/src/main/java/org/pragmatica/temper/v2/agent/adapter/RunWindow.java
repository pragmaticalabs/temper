package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.window.SealWindow;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.lang.utils.Causes;


/// The window of one run on this host: the baseline written into `grant.json` at grant, the end read from it at seal.
public record RunWindow(TicketFiles files, WindowReader reader) implements SealWindow {
    public RunWindow(TicketFiles files, WindowReader reader) {
        this.files = files;
        this.reader = reader;
        Components.nonNull(this);
    }

    public static RunWindow runWindow(TicketFiles files, WindowReader reader) {
        return new RunWindow(files, reader);
    }

    /// The text of `grant.json` for a grant: the baseline is read now.
    public Result<String> grantText(long epoch, long answerSeq, long b) {
        return Causes.cause("RED-FIRST STUB").result();
    }

    @Override
    public Result<Window> atSeal(TicketId id, boolean isolated, Exit exit) {
        return Causes.cause("RED-FIRST STUB").result();
    }
}

package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.time.Clock;

import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.window.WindowReader;


/// The window's production composition: the reads of AD5a over the real host.
public sealed interface WindowAdapters {
    /// The run window of this host, over `/`, the process runner and the system clock.
    static RunWindow production(TicketFiles tickets) {
        return RunWindow.runWindow(tickets, reader(Path.of("/"), HostAdapters.processRunner(), Clock.systemUTC()));
    }

    /// The reader over a host rooted at `root`.
    static WindowReader reader(Path root, CommandRunner runner, Clock clock) {
        return WindowReader.windowReader(path -> Causes.cause("RED-FIRST STUB").result(),
                                         HostDirectories.rootedDirectories(root),
                                         runner,
                                         clock);
    }

    record unused() implements WindowAdapters {}
}

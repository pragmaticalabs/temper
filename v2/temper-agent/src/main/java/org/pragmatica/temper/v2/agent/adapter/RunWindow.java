package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.GrantRecord;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.window.SealWindow;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The window of one run on this host: the baseline is written into `grant.json` at grant, the end is read at seal from the
/// baseline that file holds. The run's own cgroups are named from its id and nothing else (D714), so no other unit's cgroup is
/// read: the other units' kills are already in the root children's counters (D872-875).
public record RunWindow(TicketFiles files, WindowReader reader, AgentCgroup agent) implements SealWindow {
    public RunWindow(TicketFiles files, WindowReader reader, AgentCgroup agent) {
        this.files = files;
        this.reader = reader;
        this.agent = agent;
        Components.nonNull(this);
    }

    public static RunWindow runWindow(TicketFiles files, WindowReader reader, AgentCgroup agent) {
        return new RunWindow(files, reader, agent);
    }

    /// The text of `grant.json` for a grant: the baseline is read now, and a baseline that cannot be read fails the grant.
    public Result<String> grantText(long epoch, long answerSeq, long b) {
        return reader.baseline()
                     .map(baseline -> GrantRecord.grantRecord(epoch, answerSeq, b, baseline))
                     .flatMap(BookStores::grantText);
    }

    @Override
    public Result<Window> atSeal(TicketId id, boolean isolated, Exit exit) {
        return granted(id).flatMap(grant -> reader.close(grant.baseline(), own(id, isolated), exit));
    }

    /// A seal with no `grant.json` has no baseline, and a baseline is never assumed zero.
    private Result<GrantRecord> granted(TicketId id) {
        return files.find(id, BookPaths.GRANT)
                    .flatMap(found -> found.fold(() -> Causes.cause("No grant.json for ticket " + id.value()
                                                                   + ": no window baseline").result(),
                                                 BookStores::grantRecord));
    }

    private List<String> own(TicketId id, boolean isolated) {
        return isolated
               ? List.of(agent.jobCgroup(id), agent.isoCgroup(id))
               : List.of(agent.jobCgroup(id));
    }
}

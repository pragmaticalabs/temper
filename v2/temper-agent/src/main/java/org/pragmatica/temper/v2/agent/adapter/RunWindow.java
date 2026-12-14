package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.io.FileOps;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.GrantRecord;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.agent.window.SealWindow;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;


/// The window of one run on this host: the baseline is written into `grant.json` at grant, the end is read at seal from the
/// baseline that file holds. The run's own cgroups are named from its id and nothing else (D714), so no other unit's cgroup is
/// read: the other units' kills are already in the root children's counters (D872-875).
///
/// #354: the job unit's own `memory.events` is gone from the host when the seal reads it (systemd removes the cgroup of a unit that ended), so the unit copies it at its end
/// (`ExecStopPost`, `UnitArgv`) to `<out>/<id>/own-memory.events` and the seal reads that copy, through the same grammar the live file is read against. A run with no copy there (a copy that failed, a unit
/// started by an older agent) falls back to the live read, which fails as it did and seals `unreadable`: the window never claims a figure nobody read. An isolated run's slice is still read live.
public record RunWindow(TicketFiles files, WindowReader reader, AgentCgroup agent, Option<Path> out) implements SealWindow {
    public RunWindow(TicketFiles files, WindowReader reader, AgentCgroup agent, Option<Path> out) {
        this.files = files;
        this.reader = reader;
        this.agent = agent;
        this.out = out;
        Components.nonNull(this);
    }

    /// A window that reads every cgroup of the run live.
    public static RunWindow runWindow(TicketFiles files, WindowReader reader, AgentCgroup agent) {
        return new RunWindow(files, reader, agent, Option.none());
    }

    /// A window that reads the job unit's own counters from the copy its unit left in `out` (`<out>/<id>/own-memory.events`).
    public static RunWindow runWindow(TicketFiles files, WindowReader reader, AgentCgroup agent, Path out) {
        return new RunWindow(files, reader, agent, Option.some(out));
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

    /// The counters of the run's own cgroups: the job unit's from its copy when it left one, live otherwise; the iso slice's (isolated runs) live.
    private Result<EventCounts> own(TicketId id, boolean isolated) {
        return Result.all(job(id), iso(id, isolated)).map(EventCounts::plus);
    }

    private Result<EventCounts> job(TicketId id) {
        return copied(id).flatMap(found -> found.fold(() -> reader.ownEvents(List.of(agent.jobCgroup(id))),
                                                      Result::success));
    }

    private Result<EventCounts> iso(TicketId id, boolean isolated) {
        return isolated
               ? reader.ownEvents(List.of(agent.isoCgroup(id)))
               : Result.success(EventCounts.eventCounts(0, 0));
    }

    /// The copy of the unit's `memory.events`: none when there is no readable file, a failure when the file is there and does not fit the grammar.
    private Result<Option<EventCounts>> copied(TicketId id) {
        return out.flatMap(root -> FileOps.readBytes(root.resolve(id.value()).resolve(UnitArgv.OWN_EVENTS))
                                          .option())
                  .fold(() -> Result.success(Option.<EventCounts> none()),
                        RunWindow::counted);
    }

    private static Result<Option<EventCounts>> counted(byte[] bytes) {
        return HostText.captured(HostPath.CGROUP_MEMORY_EVENTS, new String(bytes, StandardCharsets.UTF_8))
                       .flatMap(EventCounts::eventCounts)
                       .map(Option::some);
    }

    /// A seal with no `grant.json` has no baseline, and a baseline is never assumed zero.
    private Result<GrantRecord> granted(TicketId id) {
        return files.find(id, BookPaths.GRANT)
                    .flatMap(found -> found.fold(() -> Causes.cause("No grant.json for ticket " + id.value()
                                                                   + ": no window baseline").result(),
                                                 BookStores::grantRecord));
    }
}

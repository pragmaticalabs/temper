package org.pragmatica.temper.v2.agent.adapter;

import java.time.Clock;
import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.GrantRecord;
import org.pragmatica.temper.v2.agent.book.TicketFiles;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.agent.window.OwnSnapshot;
import org.pragmatica.temper.v2.agent.window.SealWindow;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.agent.window.WindowReader;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The window of one run on this host: the baseline is written into `grant.json` at grant, the end is read at seal from the
/// baseline that file holds. The run's own cgroups are named from its id and nothing else (D714), so no other unit's cgroup is
/// read: the other units' kills are already in the root children's counters (D872-875).
///
/// I-W1 (C-364): the job unit's own `memory.events` is read as ONE snapshot, the copy the unit made at its end (`ExecStopPost`, `UnitArgv`) at the host path `<out>/<id>/own-memory.events`, by `OwnSnapshot`; the seal is ordered after it (it waits,
/// `OwnSnapshot.Pending`, until the copy exists or its bound passes, then it is `unreadable`). There is no live read of the job unit's cgroup: the one that was here fell back to a cgroup systemd had already removed, and
/// raced the copy by 2.6 s on the host (#364 B). An isolated run's slice is still read live.
public record RunWindow(TicketFiles files, WindowReader reader, AgentCgroup agent, String out, OwnSnapshot snapshot) implements SealWindow {
    public RunWindow(TicketFiles files, WindowReader reader, AgentCgroup agent, String out, OwnSnapshot snapshot) {
        this.files = files;
        this.reader = reader;
        this.agent = agent;
        this.out = out;
        this.snapshot = snapshot;
        Components.nonNull(this);
    }

    /// A window that reads the job unit's own counters from the copy its unit left in `out` (`<out>/<id>/own-memory.events`), waiting for it by `clock` (`OwnSnapshot`).
    public static RunWindow runWindow(TicketFiles files,
                                      WindowReader reader,
                                      AgentCgroup agent,
                                      String out,
                                      Clock clock) {
        return new RunWindow(files, reader, agent, out, OwnSnapshot.ownSnapshot(reader, clock));
    }

    /// The text of `grant.json` for a grant: the baseline is read now, and a baseline that cannot be read fails the grant.
    public Result<String> grantText(long epoch, long answerSeq, long b) {
        return reader.baseline()
                     .map(baseline -> GrantRecord.grantRecord(epoch, answerSeq, b, baseline))
                     .flatMap(BookStores::grantText);
    }

    @Override
    public Result<Window> atSeal(TicketId id, boolean isolated, Exit exit, Option<UtcInstant> endedAt) {
        return granted(id).flatMap(grant -> reader.close(grant.baseline(), own(id, isolated, endedAt), exit));
    }

    /// The counters of the run's own cgroups: the job unit's snapshot (the copy it left), and the iso slice's (isolated runs) live.
    private Result<EventCounts> own(TicketId id, boolean isolated, Option<UtcInstant> endedAt) {
        return snapshot.read(copy(id), iso(id, isolated), endedAt);
    }

    /// The host path of the copy the unit left (`<out>/<id>/own-memory.events`).
    private String copy(TicketId id) {
        return out + "/" + id.value() + "/" + UnitArgv.OWN_EVENTS;
    }

    private List<String> iso(TicketId id, boolean isolated) {
        return isolated
               ? List.of(agent.isoCgroup(id))
               : List.of();
    }

    /// A seal with no `grant.json` has no baseline, and a baseline is never assumed zero.
    private Result<GrantRecord> granted(TicketId id) {
        return files.find(id, BookPaths.GRANT)
                    .flatMap(found -> found.fold(() -> Causes.cause("No grant.json for ticket " + id.value()
                                                                   + ": no window baseline").result(),
                                                 BookStores::grantRecord));
    }
}

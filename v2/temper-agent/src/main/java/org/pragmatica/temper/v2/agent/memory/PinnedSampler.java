package org.pragmatica.temper.v2.agent.memory;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Supplier;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Unit.unit;


/// STUB (asz-s1 lane A, red tests only; the implementation is lane B's). The sizing signal's sampler (design asz1 section 1): one fixed-rate tick of 1 s over the running jobs, `Pinned.pinned` of each job cgroup, the
/// max kept in `<out>/<id>/own-pinned.max`. This stub samples nothing and schedules nothing, so `PinnedMaxIsThePeakTest` fails on its assertions.
public record PinnedSampler(HostFiles files, Path out, AgentCgroup agent, Supplier<List<TicketId>> running) {
    public PinnedSampler(HostFiles files, Path out, AgentCgroup agent, Supplier<List<TicketId>> running) {
        this.files = files;
        this.out = out;
        this.agent = agent;
        this.running = running;
        Components.nonNull(this);
    }

    public static PinnedSampler pinnedSampler(HostFiles files,
                                              Path out,
                                              AgentCgroup agent,
                                              Supplier<List<TicketId>> running) {
        return new PinnedSampler(files, out, agent, running);
    }

    /// One tick (1 s of the schedule): every running job's cgroup is read once.
    public Unit tick() {
        return unit();
    }

    /// The job's max pinned bytes so far; none until a sample was read.
    public Option<Long> max(TicketId id) {
        return Option.none();
    }

    /// The seconds of the job's run the sampler read its cgroup; none until a sample was read.
    public Option<Long> sampledSeconds(TicketId id) {
        return Option.none();
    }

    /// The sampler's own schedule: `tick` at a fixed rate of 1 s on the given executor, whatever the poll loop does.
    public Unit start(ScheduledExecutorService executor) {
        return unit();
    }
}

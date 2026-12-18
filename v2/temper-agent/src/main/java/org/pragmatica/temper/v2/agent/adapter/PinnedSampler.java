package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.memory.AgentCgroup;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Unit.unit;


/// The sizing signal's sampler (auto-sizing S1, design asz1 section 1): `s` is the max over the run of `Pinned.pinned` of the job's cgroup, read once a second by ONE sampler on its own fixed-rate schedule (`start`),
/// which is independent of the poll loop and of its 5-60 s backoff. `tick` is one second of that schedule: every running job's cgroup is read once. The max is kept in memory and written on growth to
/// `<out>/<id>/own-pinned.max` (write, then rename: `OwnPinnedFile`); a restarted agent reads the file before its first write for the job and merges by max, so it never lowers the figure.
///
/// A cgroup that is not there, or cannot be read, is a MISSED TICK: it adds no sample and no second, never a 0 (the one `Cgroups.jobPinned` maps absence to 0 for the residue; the sampler does not use it). Guarantee: `s` is at most
/// the true pinned peak, because a spike between two ticks is missed and a figure is never invented. The sampled seconds count the ticks that read a cgroup (`s` of a run of `T` seconds with `n` samples covers `n/T` of it).
///
/// The file also carries the sampled seconds, so it is rewritten when the max grows and every `WRITE_EVERY` sampled seconds (MARKED GUESS: 10 s; a flat run would otherwise record 1 second whatever its length, and the seal reads the
/// file, not this object). FER (degrade forward): a failed write is dropped: the figures stay in memory and the next growth or tenth second writes again; what is earned is that a failing disk never stops the sampling, and a
/// seal that finds no file records no figure (`JobMemory`), never 0. Pinned by `PinnedMaxIsThePeakTest`.
public record PinnedSampler(HostFiles files,
                            Path out,
                            AgentCgroup agent,
                            Supplier<List<TicketId>> running,
                            Map<TicketId, Figures> seen) {
    /// The sampler's file under `<out>/<id>`, beside the unit's own copies (`UnitArgv.OWN_EVENTS`): not a copy, the sampler writes it.
    public static final String OWN_PINNED = "own-pinned.max";
    /// The period of the schedule.
    public static final long PERIOD_SECONDS = 1;
    private static final String UNIT_SUFFIX = ".service";
    /// The sampled seconds between two rewrites of the file when the max does not grow.
    public static final long WRITE_EVERY = 10;

    /// What the sampler holds of one job: the max pinned bytes of its samples and the seconds sampled.
    public record Figures(long maxBytes, long seconds) {
        public Figures(long maxBytes, long seconds) {
            this.maxBytes = maxBytes;
            this.seconds = seconds;
            Components.nonNull(this);
        }

        public static Figures figures(long maxBytes, long seconds) {
            return new Figures(maxBytes, seconds);
        }

        /// The figures after one more sample.
        Figures sampled(long bytes) {
            return figures(Math.max(maxBytes, bytes), seconds + 1);
        }

        /// The figures a file written from them holds, as `Grammar.OWN_PINNED_MAX` reads them back.
        String text() {
            return maxBytes + "\n" + seconds + "\n";
        }

        /// Whether the file is rewritten for these figures, the figures of the sample before them being `prior`.
        boolean worthWriting(Option<Figures> prior) {
            return prior.fold(() -> true, before -> maxBytes > before.maxBytes() || seconds % WRITE_EVERY == 0);
        }
    }

    public PinnedSampler(HostFiles files,
                         Path out,
                         AgentCgroup agent,
                         Supplier<List<TicketId>> running,
                         Map<TicketId, Figures> seen) {
        this.files = files;
        this.out = out;
        this.agent = agent;
        this.running = running;
        this.seen = seen;
        Components.nonNull(this);
    }

    public static PinnedSampler pinnedSampler(HostFiles files,
                                              Path out,
                                              AgentCgroup agent,
                                              Supplier<List<TicketId>> running) {
        return new PinnedSampler(files, out, agent, running, new ConcurrentHashMap<>());
    }

    /// The jobs that run now: the job units that exist in the agent's cgroup parent, named `temper-job-<id>.service` (`AgentCgroup.jobCgroup`). One small directory listing, not the tickets directory. FER (degrade forward): a
    /// parent that cannot be listed this second names no job, so that second is a missed tick for every job, never a sample; a name that is no ticket id is no job.
    public static Supplier<List<TicketId>> running(HostDirectory directories, AgentCgroup agent) {
        return () -> directories.subdirectories(HostPath.cgroupRoot() + "/" + agent.parent())
                                .fold(_ -> List.<TicketId> of(),
                                      PinnedSampler::jobs);
    }

    private static List<TicketId> jobs(List<String> names) {
        return names.stream()
                    .filter(name -> name.startsWith(AgentCgroup.JOB_UNIT_PREFIX) && name.endsWith(UNIT_SUFFIX))
                    .map(name -> name.substring(AgentCgroup.JOB_UNIT_PREFIX.length(),
                                                name.length() - UNIT_SUFFIX.length()))
                    .flatMap(raw -> TicketId.ticketId(raw)
                                            .option()
                                            .stream())
                    .toList();
    }

    /// One tick (1 s of the schedule): every running job's cgroup is read once.
    public Unit tick() {
        running.get().forEach(this::sample);

        return unit();
    }

    /// The job's max pinned bytes so far; none until a sample was read.
    public Option<Long> max(TicketId id) {
        return figures(id).map(Figures::maxBytes);
    }

    /// The seconds of the job's run the sampler read its cgroup; none until a sample was read.
    public Option<Long> sampledSeconds(TicketId id) {
        return figures(id).map(Figures::seconds);
    }

    /// The sampler's own schedule: `tick` at a fixed rate of 1 s on the given executor, whatever the poll loop does.
    public Unit start(ScheduledExecutorService executor) {
        executor.scheduleAtFixedRate(this::tick, 0, PERIOD_SECONDS, TimeUnit.SECONDS);

        return unit();
    }

    private Unit sample(TicketId id) {
        return pinned(id).fold(Unit::unit, bytes -> merged(id, bytes));
    }

    /// The job cgroup's pinned bytes; none for a cgroup that is not there (a missed tick, never 0), for one that cannot be read, and for a formula that came out below zero.
    private Option<Long> pinned(TicketId id) {
        return Cgroups.cgroups(files)
                      .pinned(agent.jobCgroup(id))
                      .option()
                      .filter(Verify.Is::nonNegative);
    }

    private Unit merged(TicketId id, long bytes) {
        var prior = figures(id);
        var next = prior.map(before -> before.sampled(bytes)).or(() -> Figures.figures(bytes, 1));

        seen.put(id, next);

        return next.worthWriting(prior)
               ? stored(id, next)
               : unit();
    }

    private Unit stored(TicketId id, Figures next) {
        return OwnPinnedFile.write(file(id),
                                   next.text())
                            .fold(_ -> unit(),
                                  _ -> unit());
    }

    /// What this sampler holds of the job, else what a former agent left in the file (a restart merges by max and never lowers it).
    private Option<Figures> figures(TicketId id) {
        return option(seen.get(id)).orElse(() -> restored(id));
    }

    private Option<Figures> restored(TicketId id) {
        return OwnPinnedFile.read(file(id))
                            .fold(_ -> Option.<HostTable> none(),
                                  found -> found)
                            .flatMap(PinnedSampler::read);
    }

    private static Option<Figures> read(HostTable table) {
        return Result.all(table.plain("max_bytes"),
                          table.plain("sampled_seconds"))
                     .map(Figures::figures)
                     .option();
    }

    private Path file(TicketId id) {
        return out.resolve(id.value())
                  .resolve(OWN_PINNED);
    }
}

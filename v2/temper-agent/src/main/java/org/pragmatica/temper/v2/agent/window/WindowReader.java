package org.pragmatica.temper.v2.agent.window;

import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostDirectory;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;


/// IK's reads (D845-851): the baseline at grant, the end at seal before the release, the window by the table. Every read goes
/// through a seam (files, directory listing, `systemctl` and `journalctl` argument vectors, a clock). It reads no cgroup of any
/// other unit: the root children carry the other units' kills (the propagation fact, D872-875), and `own(r)` is the caller's
/// set of the run's own cgroups.
public record WindowReader(HostFiles files, HostDirectory directories, CommandRunner runner, Clock clock) {
    private static final String QUEUE = "temper.slice";
    private static final String JOURNAL = "journalctl -k";

    private static final DateTimeFormatter JOURNAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    public WindowReader(HostFiles files, HostDirectory directories, CommandRunner runner, Clock clock) {
        this.files = files;
        this.directories = directories;
        this.runner = runner;
        this.clock = clock;
        Components.nonNull(this);
    }

    public static WindowReader windowReader(HostFiles files,
                                            HostDirectory directories,
                                            CommandRunner runner,
                                            Clock clock) {
        return new WindowReader(files, directories, runner, clock);
    }

    /// The baseline, read at grant; the caller writes it into `grant.json`.
    public Result<WindowSample> baseline() {
        return sample();
    }

    /// The end, read at seal before the release, and the window it gives. `own` is the run's own counters (`OwnSnapshot`: the job unit's snapshot and the iso slice's), a failure when they cannot be had: never zero kills (row 3
    /// would read it as oomd). The end sample and the journal are read AFTER `own` is had (I-W1: the seal is ordered after the snapshot), so a snapshot that is not there yet (`OwnSnapshot.Pending`) is the failure, never a
    /// failed sample.
    public Result<Window> close(WindowSample baseline, Result<EventCounts> own, Exit exit) {
        return own.flatMap(ownCounts -> Result.all(sample(), journalGlobalKill(baseline)).flatMap((end, journal) -> closed(baseline,
                                                                                                                           end,
                                                                                                                           ownCounts,
                                                                                                                           journal,
                                                                                                                           exit)));
    }

    private Result<Window> closed(WindowSample baseline,
                                  WindowSample end,
                                  EventCounts own,
                                  boolean journalGlobalKill,
                                  Exit exit) {
        return end.deltasSince(baseline, own, journalGlobalKill)
                  .map(deltas -> window(deltas, exit));
    }

    private static Window window(WindowDeltas deltas, Exit exit) {
        return Window.window(WindowTable.window(deltas, exit), deltas);
    }

    private Result<WindowSample> sample() {
        return Result.all(UtcInstant.utcInstant(clock.instant()),
                          Vmstat.oomKill(files),
                          roots(),
                          queueLocal(),
                          docker())
                     .map((at, vmstat, roots, queue, docker) -> WindowSample.windowSample(at,
                                                                                          vmstat,
                                                                                          roots,
                                                                                          queue,
                                                                                          docker.mark(),
                                                                                          docker.beside()));
    }

    /// The root children that hold no job unit (`ComparisonCgroups`): `temper.slice` is not one of them.
    private Result<Map<String, EventCounts>> roots() {
        return directories.subdirectories(HostPath.cgroupRoot())
                          .flatMap(names -> pickedEvents(names, ""));
    }

    /// The counters of the candidates that are not job-holding by name, then the ones whose subtree holds a job unit dropped (`ComparisonCgroups.picked`). A counter that cannot be read fails first; a subtree that cannot be
    /// walked fails the read, never reads as "holds no job unit".
    private Result<Map<String, EventCounts>> pickedEvents(List<String> names, String level) {
        return allEvents(names.stream().filter(name -> !ComparisonCgroups.named(level + "/" + name)).toList(),
                         level).map(WindowReader::present)
                        .flatMap(found -> keepFree(found, level));
    }

    private Result<Map<String, EventCounts>> keepFree(Map<String, EventCounts> found, String level) {
        return ComparisonCgroups.picked(directories,
                                        level,
                                        List.copyOf(found.keySet()))
                                .map(kept -> found.entrySet()
                                                  .stream()
                                                  .filter(entry -> kept.contains(entry.getKey()))
                                                  .collect(Collectors.toMap(Entry::getKey, Entry::getValue)));
    }

    /// The counters of each named cgroup under `holder` (`""` for the root); one that is gone by now is dropped, never read as zero.
    private Result<List<Option<Entry<String, EventCounts>>>> allEvents(List<String> names, String holder) {
        return Result.allOf(names.stream().map(name -> childEvents(name, holder)).toList());
    }

    private Result<Option<Entry<String, EventCounts>>> childEvents(String name, String holder) {
        return HostText.find(files,
                             HostPath.CGROUP_MEMORY_EVENTS,
                             holder.isEmpty()
                             ? name
                             : holder + "/" + name)
                       .flatMap(found -> named(name, found));
    }

    private static Result<Option<Entry<String, EventCounts>>> named(String name, Option<HostTable> found) {
        return found.fold(() -> success(none()), table -> counted(name, table));
    }

    private static Result<Option<Entry<String, EventCounts>>> counted(String name, HostTable table) {
        return EventCounts.eventCounts(table).map(counts -> some(Map.entry(name, counts)));
    }

    private static Map<String, EventCounts> present(List<Option<Entry<String, EventCounts>>> entries) {
        return entries.stream()
                      .flatMap(Option::stream)
                      .collect(Collectors.toMap(Entry::getKey, Entry::getValue));
    }

    private Result<Long> queueLocal() {
        return events(QUEUE, HostPath.CGROUP_MEMORY_EVENTS_LOCAL).map(EventCounts::oom);
    }

    /// `cgroup` as `systemctl` spells it (one leading slash) or as a name under the root: `HostPath.in` takes both and refuses
    /// anything that is not a path of names.
    private Result<EventCounts> events(String cgroup, HostPath entry) {
        return EventCounts.eventCounts(files, entry, cgroup);
    }

    /// The counters of cgroups read now: a cgroup that is gone is a failure. Package-private: the window package alone reads a cgroup live (I-W1; the job unit is never read so, `OwnSnapshot` reads the iso slice).
    Result<EventCounts> ownEvents(List<String> cgroups) {
        return Result.allOf(cgroups.stream().map(cgroup -> events(cgroup, HostPath.CGROUP_MEMORY_EVENTS)).toList()).map(WindowReader::total);
    }

    private static EventCounts total(List<EventCounts> parts) {
        return parts.stream()
                    .reduce(EventCounts.eventCounts(0, 0),
                            EventCounts::plus);
    }

    /// What the docker unit gives: its mark, and the kills of the cgroups beside it that hold no job unit.
    private record Docker(DockerMark mark, Map<String, EventCounts> beside) {}

    private record Observed(long unitKills, Map<String, EventCounts> beside) {}

    private Result<Docker> docker() {
        return dockerOf(DockerUnit.dockerUnit(runner));
    }

    private Result<Docker> dockerOf(DockerUnit unit) {
        return Result.all(unit.controlGroup().flatMap(this::unitAndBeside),
                          unit.restarts(),
                          unit.activeEnter())
                     .map((observed, restarts, activeEnter) -> new Docker(DockerMark.dockerMark(observed.unitKills(),
                                                                                                restarts,
                                                                                                activeEnter),
                                                                          observed.beside()));
    }

    /// The unit's own cgroup is read first: its `ControlGroup` is checked there as a path of names, and only a name that passed is listed for the cgroups beside it.
    private Result<Observed> unitAndBeside(String controlGroup) {
        return unitKills(controlGroup).flatMap(kills -> beside(controlGroup).map(found -> new Observed(kills, found)));
    }

    private Result<Long> unitKills(String controlGroup) {
        return controlGroup.isBlank()
               ? success(0L)
               : events(controlGroup, HostPath.CGROUP_MEMORY_EVENTS).map(EventCounts::oomKill);
    }

    /// C-R1-OOM-ATTRIB, restated by I-W2. Counted: the `oom_kill` of each cgroup beside the docker unit in the cgroup that holds it (the parent of the unit's `ControlGroup` as `systemctl --user show` reports it, never a
    /// literal path or uid): with rootless docker on the cgroupfs driver the job containers sit in `app.slice/<container id>`, beside the unit and not inside it (r1, `oom_memcg=/temper.slice task_memcg=.../app.slice/<id>`). Not
    /// counted: the docker unit's own cgroup (it is `dep`, row 4), the holder's own counter (the holder holds every job unit, so a job's own kill shows in it: #364 A), a job unit or an iso slice in the holder, and a cgroup
    /// outside the holder. `ComparisonCgroups` picks. A container whose cgroup is gone before the read took its counter with it, and its kill is not seen here (the holder's hierarchical counter that kept it is refused). A unit
    /// whose `ControlGroup` has no usable holder (no parent, or directly under `temper.slice`) fails the close, never reads its own cgroup. Lapses when #256 (the systemd cgroup driver) puts the containers under a unit this
    /// window already reads.
    private Result<Map<String, EventCounts>> beside(String controlGroup) {
        return controlGroup.isBlank()
               ? success(Map.of())
               : ComparisonCgroups.holder(controlGroup).flatMap(holder -> besideIn(holder, controlGroup));
    }

    /// The exact complement below the root (C-364 ruling): at every level of the path from the root to the docker unit (the root's own children are `roots`), every sibling of the path that holds no job unit. A child on the path
    /// (a prefix of the unit's `ControlGroup`, the docker unit itself at the last level) is not a sibling. Keys are the child's name at the holder's level and its path from the root above it (leading slash).
    private Result<Map<String, EventCounts>> besideIn(String holder, String controlGroup) {
        return Result.allOf(HostText.levels(holder)
                                    .stream()
                                    .map(level -> siblings(level, holder, controlGroup))
                                    .toList()).map(WindowReader::merged);
    }

    private Result<Map<String, EventCounts>> siblings(String level, String holder, String controlGroup) {
        return directories.subdirectories(HostPath.cgroupRoot() + level)
                          .map(names -> names.stream()
                                             .filter(name -> !onThePath(level + "/" + name, controlGroup))
                                             .toList())
                          .flatMap(names -> pickedEvents(names, level))
                          .map(found -> keyed(found,
                                              level.equals(holder)
                                              ? ""
                                              : level + "/"));
    }

    private static boolean onThePath(String cgroup, String controlGroup) {
        return controlGroup.equals(cgroup) || controlGroup.startsWith(cgroup + "/");
    }

    private static Map<String, EventCounts> keyed(Map<String, EventCounts> found, String prefix) {
        return found.entrySet()
                    .stream()
                    .collect(Collectors.toMap(entry -> prefix + entry.getKey(),
                                              Entry::getValue));
    }

    private static Map<String, EventCounts> merged(List<Map<String, EventCounts>> levels) {
        return levels.stream()
                     .flatMap(level -> level.entrySet()
                                            .stream())
                     .collect(Collectors.toMap(Entry::getKey, Entry::getValue));
    }

    /// The journal is a tie-break that may only add `host-oom` (D837-838), but a read of it that fails is not "no line": uid
    /// `temper` is in `systemd-journal` (D837), so a journal that cannot be run, exits non-zero or whose kill line fits no shape is
    /// `Unreadable` and fails the close, the way every other host read does (C-S2-HOSTREAD M2); the caller alarms. The line is
    /// matched by `HostText.globalKill` (a grammar shape), not by a substring.
    private Result<Boolean> journalGlobalKill(WindowSample baseline) {
        var command = journalCommand(baseline);

        return runner.run(command)
                     .flatMap(output -> output.stdout(command))
                     .flatMap(text -> HostText.globalKill(JOURNAL, text));
    }

    private static List<String> journalCommand(WindowSample baseline) {
        return List.of("journalctl",
                       "--no-pager",
                       "-k",
                       "-o",
                       "cat",
                       "--since",
                       JOURNAL_TIME.format(baseline.at().value()));
    }
}

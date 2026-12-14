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

    /// The end, read at seal before the release, and the window it gives. `own` are the cgroups of the run's own subtree
    /// (the job unit's, and the iso slice's for an isolated job); a cgroup that is gone is a failure, never zero kills (row 3
    /// would read it as oomd).
    public Result<Window> close(WindowSample baseline, List<String> own, Exit exit) {
        return close(baseline, ownEvents(own), exit);
    }

    /// The same close over the run's own counters already read: `own` is the sum of the run's own cgroups' `memory.events`, taken where the cgroup still existed (#354).
    public Result<Window> close(WindowSample baseline, Result<EventCounts> own, Exit exit) {
        return Result.all(sample(), own, journalGlobalKill(baseline)).flatMap((end, ownCounts, journal) -> closed(baseline,
                                                                                                                             end,
                                                                                                                             ownCounts,
                                                                                                                             journal,
                                                                                                                             exit));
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
                     .map(WindowSample::windowSample);
    }

    private Result<Map<String, EventCounts>> roots() {
        return directories.subdirectories(HostPath.cgroupRoot())
                          .flatMap(this::allRootEvents)
                          .map(WindowReader::present);
    }

    private Result<List<Option<Entry<String, EventCounts>>>> allRootEvents(List<String> names) {
        return Result.allOf(names.stream().map(this::rootEvents).toList());
    }

    private Result<Option<Entry<String, EventCounts>>> rootEvents(String name) {
        return HostText.find(files, HostPath.CGROUP_MEMORY_EVENTS, name).flatMap(found -> named(name, found));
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

    /// The counters of cgroups read now: a cgroup that is gone is a failure.
    public Result<EventCounts> ownEvents(List<String> cgroups) {
        return Result.allOf(cgroups.stream().map(cgroup -> events(cgroup, HostPath.CGROUP_MEMORY_EVENTS)).toList()).map(WindowReader::total);
    }

    private static EventCounts total(List<EventCounts> parts) {
        return parts.stream()
                    .reduce(EventCounts.eventCounts(0, 0),
                            EventCounts::plus);
    }

    private Result<DockerMark> docker() {
        return dockerMark(DockerUnit.dockerUnit(runner));
    }

    private Result<DockerMark> dockerMark(DockerUnit unit) {
        return Result.all(unit.controlGroup().flatMap(this::unitAndServiceKills),
                          unit.restarts(),
                          unit.activeEnter())
                     .map((kills, restarts, activeEnter) -> DockerMark.dockerMark(kills.unit(),
                                                                                  kills.service(),
                                                                                  restarts,
                                                                                  activeEnter));
    }

    private record Kills(long unit, long service) {}

    private Result<Kills> unitAndServiceKills(String controlGroup) {
        return Result.all(unitKills(controlGroup), serviceKills(controlGroup)).map(Kills::new);
    }

    private Result<Long> unitKills(String controlGroup) {
        return controlGroup.isBlank()
               ? success(0L)
               : events(controlGroup, HostPath.CGROUP_MEMORY_EVENTS).map(EventCounts::oomKill);
    }

    /// C-R1-OOM-ATTRIB. Counted: the `oom_kill` of the cgroup that holds the docker unit, the parent of the unit's `ControlGroup`
    /// as `systemctl --user show` reports it (`app.slice` of the docker user service), never a literal path or uid. With rootless
    /// docker on the cgroupfs driver the job containers sit in `app.slice/<container id>`, beside the unit and not inside it (r1,
    /// `oom_memcg=/temper.slice task_memcg=.../app.slice/<id>`), so the unit's own cgroup misses them; the parent counts the unit,
    /// every container and any other unit in it. Not counted: a cgroup outside that parent (the user manager's other slices), and
    /// the job's own unit (`temper.slice/temper-job-<id>.service`), which is read as `own` and is not under the user manager.
    /// A unit whose `ControlGroup` has no usable holder (no parent, or directly under `temper.slice`) fails the close, never reads its own cgroup. Lapses when #256 (the systemd cgroup driver) puts the
    /// containers under a unit this window already reads.
    private Result<Long> serviceKills(String controlGroup) {
        return controlGroup.isBlank()
               ? success(0L)
               : HostText.holdingGroup(controlGroup)
                         .flatMap(holder -> events(holder, HostPath.CGROUP_MEMORY_EVENTS))
                         .map(EventCounts::oomKill);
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

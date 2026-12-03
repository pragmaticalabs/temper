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
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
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
    private static final String GLOBAL_KILL = "Out of memory: Killed process";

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
        return Result.all(sample(), ownEvents(own)).map((end, ownCounts) -> closed(baseline, end, ownCounts, exit));
    }

    private Window closed(WindowSample baseline, WindowSample end, EventCounts own, Exit exit) {
        return window(end.deltasSince(baseline, own, journalGlobalKill(baseline)), exit);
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

    private Result<EventCounts> events(String cgroup, HostPath entry) {
        return EventCounts.eventCounts(files, entry, underRoot(cgroup));
    }

    private Result<EventCounts> ownEvents(List<String> cgroups) {
        return Result.allOf(cgroups.stream().map(cgroup -> events(cgroup, HostPath.CGROUP_MEMORY_EVENTS)).toList()).map(WindowReader::total);
    }

    private static EventCounts total(List<EventCounts> parts) {
        return parts.stream()
                    .reduce(EventCounts.eventCounts(0, 0),
                            EventCounts::plus);
    }

    /// `systemctl` spells a cgroup with a leading slash; the table's entry takes the name under the cgroup root. One name token,
    /// not host text: the slashes are dropped by character, which the grammar parser has no part in (facts: marked guess, the
    /// home for it would be `HostPath.in`, a WP1 file).
    private static String underRoot(String cgroup) {
        return cgroup.chars()
                     .dropWhile(character -> character == '/')
                     .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                     .toString();
    }

    private Result<DockerMark> docker() {
        return dockerMark(DockerUnit.dockerUnit(runner));
    }

    private Result<DockerMark> dockerMark(DockerUnit unit) {
        return Result.all(unit.controlGroup().flatMap(this::unitKills),
                          unit.restarts(),
                          unit.activeEnter())
                     .map(DockerMark::dockerMark);
    }

    private Result<Long> unitKills(String controlGroup) {
        return controlGroup.isBlank()
               ? success(0L)
               : events(controlGroup, HostPath.CGROUP_MEMORY_EVENTS).map(EventCounts::oomKill);
    }

    /// Strategy DESIGN-OUT (facts G-d): the journal is a tie-break that may only add `host-oom` (D837-838), so a journal that
    /// cannot be run, exits non-zero or lacks the line is no evidence, and the counters carry the verdict. The guarantee is the
    /// table's shape (no row reads the journal's absence); `JournalOnlyAddsLostTest` pins it.
    private boolean journalGlobalKill(WindowSample baseline) {
        return runner.run(journalCommand(baseline))
                     .fold(_ -> false, WindowReader::holdsGlobalKill);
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

    private static boolean holdsGlobalKill(CommandOutput output) {
        return output.exit() == 0 && output.output()
                                           .contains(GLOBAL_KILL);
    }
}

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
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.option;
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

    private static final List<String> SHOW = List.of("systemctl",
                                                     "--user",
                                                     "show",
                                                     "temper-docker.service",
                                                     "-p",
                                                     "NRestarts",
                                                     "-p",
                                                     "ActiveEnterTimestamp",
                                                     "-p",
                                                     "ControlGroup");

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
                          vmstat(),
                          roots(),
                          queueLocal(),
                          docker())
                     .map(WindowSample::windowSample);
    }

    private Result<Long> vmstat() {
        return files.read(HostPath.VMSTAT.path())
                    .flatMap(text -> CounterText.field("vmstat", text, "oom_kill"));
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
        return files.find(cgroupFile(HostPath.CGROUP_MEMORY_EVENTS, name))
                    .flatMap(found -> parsed(name, found));
    }

    private static Result<Option<Entry<String, EventCounts>>> parsed(String name, Option<String> found) {
        return found.fold(() -> success(none()), text -> named(name, text));
    }

    private static Result<Option<Entry<String, EventCounts>>> named(String name, String text) {
        return EventCounts.eventCounts(text).map(counts -> some(Map.entry(name, counts)));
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
        return files.read(cgroupFile(entry, cgroup))
                    .flatMap(EventCounts::eventCounts);
    }

    private Result<EventCounts> ownEvents(List<String> cgroups) {
        return Result.allOf(cgroups.stream().map(cgroup -> events(cgroup, HostPath.CGROUP_MEMORY_EVENTS)).toList()).map(WindowReader::total);
    }

    private static EventCounts total(List<EventCounts> parts) {
        return parts.stream()
                    .reduce(EventCounts.eventCounts(0, 0),
                            EventCounts::plus);
    }

    /// `systemctl show` spells a cgroup with a leading slash; the table's entry takes the name under the cgroup root.
    private static String cgroupFile(HostPath entry, String cgroup) {
        return entry.in(cgroup.replaceAll("^/+", ""));
    }

    private Result<DockerMark> docker() {
        return runner.run(SHOW)
                     .flatMap(WindowReader::shown)
                     .flatMap(this::dockerMark);
    }

    private static Result<Map<String, String>> shown(CommandOutput output) {
        return output.exit() == 0
               ? success(properties(output.output()))
               : HostError.NotRun.notRun(String.join(" ", SHOW),
                                         "exit " + output.exit() + ": " + output.output().strip())
                                 .result();
    }

    private static Map<String, String> properties(String text) {
        return text.lines()
                   .filter(line -> line.contains("="))
                   .collect(Collectors.toMap(line -> line.substring(0,
                                                                    line.indexOf('=')),
                                             line -> line.substring(line.indexOf('=') + 1),
                                             (first, second) -> second));
    }

    private Result<DockerMark> dockerMark(Map<String, String> properties) {
        return Result.all(property(properties, "ControlGroup").flatMap(this::unitKills),
                          property(properties, "NRestarts").flatMap(text -> HostText.number("NRestarts", text)),
                          property(properties, "ActiveEnterTimestamp"))
                     .map(DockerMark::dockerMark);
    }

    private static Result<String> property(Map<String, String> properties, String key) {
        return option(properties.get(key)).toResult(HostError.Malformed.malformed("systemctl show", "no property " + key));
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

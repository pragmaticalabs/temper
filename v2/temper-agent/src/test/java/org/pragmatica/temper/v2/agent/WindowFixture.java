package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.agent.window.WindowReader;


/// A fake host for the window reads: cgroup, `/proc/vmstat` and `memory.events` files under a temp root, a fake `systemctl`
/// and `journalctl` behind the command seam, and a fixed clock.
final class WindowFixture {
    static final Instant START = Instant.parse("2026-12-03T10:00:00Z");

    static final String DOCKER_GROUP = "/user.slice/user-1001.slice/user@1001.service/app.slice/temper-docker.service";

    /// The cgroup layout rehearsed on r1 (rootless docker, driver cgroupfs): the user manager sits inside `temper.slice`, and the
    /// containers sit in `app.slice` beside the docker unit, not inside it.
    static final String R1_DOCKER_GROUP = "/temper.slice/user@1001.service/app.slice/temper-docker.service";

    private final Path root;
    private final FakeHost host;
    private final List<List<String>> calls = new ArrayList<>();
    private final Map<String, String> properties = new HashMap<>();
    private Option<CommandOutput> showFailure = Option.none();
    private Result<CommandOutput> journal = Result.success(CommandOutput.commandOutput(0, ""));

    private WindowFixture(Path root) {
        this.root = root;
        this.host = FakeHost.under(root);
    }

    static WindowFixture under(Path root) {
        return new WindowFixture(root);
    }

    HostFiles files() {
        return host.files();
    }

    /// Where a host path sits on disk under the fixture's root, for the tests that deny access to it.
    Path onDisk(String hostPath) {
        return root.resolve("." + hostPath);
    }

    WindowFixture vmstat(long oomKill) {
        host.file(HostPath.VMSTAT.path(), "nr_free_pages 123\noom_kill " + oomKill + "\npgfault 9\n");

        return this;
    }

    private static String events(long oom, long oomKill) {
        return "low 0\nhigh 0\nmax 0\noom " + oom + "\noom_kill " + oomKill + "\noom_group_kill 0\n";
    }

    WindowFixture root(String name, long oomKill, long oom) {
        host.file(HostPath.CGROUP_MEMORY_EVENTS.in(name).unwrap(),
                  events(oom, oomKill));

        return this;
    }

    WindowFixture bareRoot(String name) {
        host.file(HostPath.cgroupRoot() + "/" + name + "/cgroup.procs", "");

        return this;
    }

    /// A root child that is gone at the end: its whole cgroup directory removed, as a unit that stopped and was cleaned up.
    WindowFixture goneRoot(String name) {
        try (var walk = Files.walk(onDisk(HostPath.cgroupRoot() + "/" + name))) {
            walk.sorted(Comparator.reverseOrder()).forEach(WindowFixture::delete);

            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void delete(Path path) {
        try {
            Files.delete(path);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    WindowFixture queueLocal(long oom) {
        host.file(HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in("temper.slice").unwrap(),
                  events(oom, 0));

        return this;
    }

    WindowFixture own(String cgroup, long oom, long oomKill) {
        host.file(HostPath.CGROUP_MEMORY_EVENTS.in(cgroup).unwrap(),
                  events(oom, oomKill));

        return this;
    }

    /// The run's own counters as the fake host's files give them now, for a test about the window reader and not about the snapshot (`OwnSnapshot`): the sum of the cgroups' `memory.events`, a cgroup that is gone a failure.
    Result<EventCounts> ownOf(List<String> cgroups) {
        return Result.allOf(cgroups.stream().map(cgroup -> EventCounts.eventCounts(host.files(), HostPath.CGROUP_MEMORY_EVENTS, cgroup)).toList())
                     .map(parts -> parts.stream().reduce(EventCounts.eventCounts(0, 0), EventCounts::plus));
    }

    /// The copy the job unit left of its own `memory.events` at its end (`<out>/<id>/own-memory.events`, a host path), as the seal's one snapshot of it (`OwnSnapshot`).
    WindowFixture unitCopy(String out, String id, long oom, long oomKill) {
        return unitCopyText(out, id, events(oom, oomKill));
    }

    /// The same copy with the text the test gives (one that fits no `memory.events` grammar, say).
    WindowFixture unitCopyText(String out, String id, String text) {
        host.file(out + "/" + id + "/own-memory.events", text);

        return this;
    }

    /// The copies the job unit left of its own `memory.peak` and `memory.stat` at its end (#470), as the seal reads them.
    WindowFixture unitMemory(String out, String id, String peak, String stat) {
        host.file(out + "/" + id + "/own-memory.peak", peak);
        host.file(out + "/" + id + "/own-memory.stat", stat);

        return this;
    }

    /// The cgroup of a unit that never ran: its events file is not on the host.
    WindowFixture ownGone(String cgroup) {
        try {
            Files.deleteIfExists(onDisk(HostPath.CGROUP_MEMORY_EVENTS.in(cgroup).unwrap()));
            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    WindowFixture docker(long restarts, String activeEnter, String controlGroup, long oomKill) {
        properties.put("NRestarts", Long.toString(restarts));
        properties.put("ControlGroup", controlGroup);
        properties.put("ActiveEnterTimestamp", activeEnter);

        return controlGroup.isEmpty()
               ? this
               : own(controlGroup.substring(1), 0, oomKill).serviceEvents(controlGroup, 0, oomKill);
    }

    /// The `memory.events` of the cgroup that holds the docker unit (its `app.slice`): hierarchical, so it counts the unit, the
    /// containers beside it and any other unit in it.
    WindowFixture serviceEvents(String dockerGroup, long oom, long oomKill) {
        return own(parentOf(dockerGroup).substring(1), oom, oomKill);
    }

    /// A cgroup that sits beside the docker unit in its `app.slice` (a container's `<64-hex id>`, or another user unit).
    WindowFixture beside(String dockerGroup, String name, long oom, long oomKill) {
        return own(parentOf(dockerGroup).substring(1) + "/" + name, oom, oomKill);
    }

    /// A cgroup beside the docker unit that is gone at the end: a killed container's directory goes with it.
    WindowFixture goneBeside(String dockerGroup, String name) {
        try (var walk = Files.walk(onDisk(HostPath.cgroupRoot() + parentOf(dockerGroup) + "/" + name))) {
            walk.sorted(Comparator.reverseOrder()).forEach(WindowFixture::delete);

            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /// The cgroup that holds the docker unit is gone at the end, with everything in it.
    WindowFixture goneHolder(String dockerGroup) {
        try (var walk = Files.walk(onDisk(HostPath.cgroupRoot() + parentOf(dockerGroup)))) {
            walk.sorted(Comparator.reverseOrder()).forEach(WindowFixture::delete);

            return this;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String parentOf(String group) {
        return group.substring(0, group.lastIndexOf('/'));
    }

    /// The unit's `ControlGroup` climbs out of the cgroup root, and an events file sits where that climb would land.
    WindowFixture dockerClimbing(String controlGroup) {
        properties.put("NRestarts", "0");
        properties.put("ControlGroup", controlGroup);
        properties.put("ActiveEnterTimestamp", "Thu 2026-12-03 09:00:00 UTC");
        host.file(Path.of(HostPath.cgroupRoot() + controlGroup + "/memory.events").normalize().toString(),
                  events(0, 0));

        return this;
    }

    WindowFixture dockerQuiet() {
        return docker(0, "Thu 2026-12-03 09:00:00 UTC", DOCKER_GROUP, 0);
    }

    WindowFixture showFails(int exit, String output) {
        showFailure = Option.some(CommandOutput.commandOutput(exit, output));

        return this;
    }

    WindowFixture journal(String text) {
        return journalExit(0, text);
    }

    WindowFixture journalExit(int exit, String text) {
        journal = Result.success(CommandOutput.commandOutput(exit, text));

        return this;
    }

    WindowFixture journalFails() {
        journal = HostError.NotRun.notRun("journalctl", "not found").result();

        return this;
    }

    List<List<String>> journalCalls() {
        return callsOf("journalctl");
    }

    List<List<String>> showCalls() {
        return callsOf("systemctl");
    }

    private List<List<String>> callsOf(String command) {
        return calls.stream()
                    .filter(argv -> argv.getFirst()
                                        .equals(command))
                    .toList();
    }

    private Result<CommandOutput> answer(List<String> argv) {
        calls.add(argv);

        return argv.getFirst()
                   .equals("journalctl")
               ? journal
               : Result.success(show(argv));
    }

    /// `systemctl show --property=<name> --value`: the property's value alone and a line end, as systemctl writes it.
    private CommandOutput show(List<String> argv) {
        return showFailure.or(() -> CommandOutput.commandOutput(0, properties.getOrDefault(propertyOf(argv), "") + "\n"));
    }

    private static String propertyOf(List<String> argv) {
        return argv.stream()
                   .filter(argument -> argument.startsWith("--property="))
                   .findFirst()
                   .map(argument -> argument.substring("--property=".length()))
                   .orElseThrow();
    }

    /// The fixture's command answers, for a test that wraps them (to log the order of the commands asked).
    CommandRunner runner() {
        return this::answer;
    }

    WindowReader reader() {
        return readerOver(host.files());
    }

    /// The reader over the given file seam (a recording wrapper of the fixture's own files, for the tests that pin the paths asked).
    WindowReader readerOver(HostFiles files) {
        return WindowReader.windowReader(files,
                                         HostDirectories.rootedDirectories(root),
                                         (CommandRunner) this::answer,
                                         Clock.fixed(START, ZoneOffset.UTC));
    }
}

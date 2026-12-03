package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.window.WindowReader;


/// A fake host for the window reads: cgroup, `/proc/vmstat` and `memory.events` files under a temp root, a fake `systemctl`
/// and `journalctl` behind the command seam, and a fixed clock.
final class WindowFixture {
    static final Instant START = Instant.parse("2026-12-03T10:00:00Z");

    static final String DOCKER_GROUP = "/user.slice/user-1001.slice/user@1001.service/app.slice/temper-docker.service";

    private final Path root;
    private final FakeHost host;
    private final List<List<String>> calls = new ArrayList<>();
    private Result<CommandOutput> show = Result.success(CommandOutput.commandOutput(0, ""));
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
        host.file(HostPath.CGROUP_MEMORY_EVENTS.in(name), events(oom, oomKill));

        return this;
    }

    WindowFixture bareRoot(String name) {
        host.file(HostPath.cgroupRoot() + "/" + name + "/cgroup.procs", "");

        return this;
    }

    WindowFixture queueLocal(long oom) {
        host.file(HostPath.CGROUP_MEMORY_EVENTS_LOCAL.in("temper.slice"), events(oom, 0));

        return this;
    }

    WindowFixture own(String cgroup, long oom, long oomKill) {
        host.file(HostPath.CGROUP_MEMORY_EVENTS.in(cgroup), events(oom, oomKill));

        return this;
    }

    WindowFixture docker(long restarts, String activeEnter, String controlGroup, long oomKill) {
        show = Result.success(CommandOutput.commandOutput(0,
                                                          "NRestarts=" + restarts
                                                         + "\nControlGroup=" + controlGroup
                                                         + "\nActiveEnterTimestamp=" + activeEnter
                                                         + "\n"));

        return controlGroup.isEmpty()
               ? this
               : own(controlGroup.substring(1), 0, oomKill);
    }

    WindowFixture dockerQuiet() {
        return docker(0, "Thu 2026-12-03 09:00:00 UTC", DOCKER_GROUP, 0);
    }

    WindowFixture showFails(int exit, String output) {
        show = Result.success(CommandOutput.commandOutput(exit, output));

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
               : show;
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

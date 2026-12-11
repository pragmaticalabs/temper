package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.TreeAdapters;
import org.pragmatica.temper.v2.agent.drift.Drift;
import org.pragmatica.temper.v2.agent.drift.DriftReading;
import org.pragmatica.temper.v2.agent.drift.DriftTerms;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTree;

/// A clean fake host for the drift guard: the three slices at their terms, `init.scope` holding PID 1, the user manager (uid
/// 1001, pid 4242) in `temper.slice`, eight empty mount units, the group set of `temper` is {temper} in the database and on the live sets, cron and at
/// fenced, a rootless `temper-docker`. A test changes one thing and reads again.
final class DriftFixture {
    static final long Q = 40_000_000_000L;
    static final long L = 8_000_000_000L;
    static final long S = 6_000_000_000L;
    static final long MIN_FREE = 67_584;
    static final long WATERMARK_SCALE = 10;
    static final int UID = 1001;
    static final int MANAGER_PID = 4242;
    static final long MIB = 1024L * 1024L;
    static final String MAIN_PID = "systemctl show user@1001.service --property=MainPID --value";
    static final String DOCKER_ADJ = "systemctl --user show temper-docker.service --property=OOMScoreAdjust --value";
    static final String ID_GROUPS = "id -Gn temper";
    static final String PASSWD_ROW = "getent passwd temper";
    static final String CRONTAB = "crontab -l";
    static final String ATQ = HostPath.ATQ.path();
    static final String DOCKER_SECURITY = "docker -H unix:///run/user/1001/docker.sock info --format {{json .SecurityOptions}}";
    static final String DOCKER_ROOT = "docker -H unix:///run/user/1001/docker.sock info --format {{.DockerRootDir}}";
    static final String CRON_REFUSAL = "You (temper) are not allowed to use this program (crontab)\nSee crontab(1) for more information\n";
    static final String ROOTLESS = "[\"name=seccomp,profile=builtin\",\"name=rootless\"]\n";
    static final String TEMPER_ROOT = "/var/lib/temper-docker\n";

    final Path dir;
    final FakeHost host;
    final FakeCommands commands = new FakeCommands();

    private DriftFixture(Path dir) {
        this.dir = dir;
        this.host = FakeHost.under(dir);
    }

    static DriftTerms terms() {
        return DriftTerms.driftTerms(Q, L, S, MIN_FREE, WATERMARK_SCALE).unwrap();
    }

    static DriftFixture clean(Path dir) {
        var fixture = new DriftFixture(dir);

        fixture.cgroups();
        fixture.proc();
        fixture.scriptCommands();
        return fixture;
    }

    /// `atq` is installed: its file is on the fake host (the fence by absence is the clean fixture's state, no file).
    DriftFixture atqInstalled() {
        host.file(ATQ, "#!/bin/sh\n");
        return this;
    }

    Result<DriftReading> read() {
        return Drift.read(host.files(), TreeAdapters.rootedTree(dir), commands, terms(), TEMPER_ROOT.strip());
    }

    /// The read through a tree the test altered (a cgroup listed and then gone), over the same fake files.
    Result<DriftReading> readThrough(HostTree tree) {
        return Drift.read(host.files(), tree, commands, terms(), TEMPER_ROOT.strip());
    }

    /// The real tree over the fake files, for a test that alters it.
    HostTree tree() {
        return TreeAdapters.rootedTree(dir);
    }

    /// A host file that is gone (a process that exited, a cgroup removed).
    DriftFixture remove(String hostPath) {
        try {
            Files.delete(dir.resolve("." + hostPath).normalize());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return this;
    }

    DriftReading readOk() {
        return read().unwrap();
    }

    /// A cgroup under the root: `cgroup.events`, `memory.current`, `memory.stat` and `memory.oom.group` = 0.
    DriftFixture cgroup(String name, boolean populated, long current) {
        host.file(HostPath.CGROUP_EVENTS.in(name).unwrap(), "populated " + (populated ? 1 : 0) + "\nfrozen 0\n");
        host.cgroup(name, current, FakeHost.stat(0, 0, 0, 0, 0));
        return oomGroup(name, 0);
    }

    DriftFixture oomGroup(String name, int value) {
        host.file(HostPath.CGROUP_OOM_GROUP.in(name).unwrap(), value + "\n");
        return this;
    }

    DriftFixture memoryMax(String name, long value) {
        host.file(HostPath.CGROUP_MEMORY_MAX.in(name).unwrap(), value + "\n");
        return this;
    }

    private void cgroups() {
        cgroup("temper.slice", true, 10 * MIB).memoryMax("temper.slice", Q);
        cgroup("temper.slice/user@1001.service", true, 5 * MIB);
        cgroup("temper.slice/temper-bg.slice", false, 0);
        cgroup("temper.slice/temper-iso-7.slice", true, 2 * MIB);
        cgroup("user.slice", true, 100 * MIB).memoryMax("user.slice", L);
        cgroup("user.slice/user-1001.slice", true, 20 * MIB);
        cgroup("system.slice", true, 200 * MIB).memoryMax("system.slice", S);
        cgroup("system.slice/sshd.service", true, 10 * MIB);
        cgroup("init.scope", true, 12 * MIB);
        cgroup("dev-hugepages.mount", false, 4096);
        cgroup("sys-kernel-debug.mount", false, 4096);
        cgroup("sys-kernel-tracing.mount", false, 4096);
    }

    private void proc() {
        host.file(HostPath.VM_MIN_FREE_KBYTES.path(), MIN_FREE + "\n")
            .file(HostPath.VM_WATERMARK_SCALE_FACTOR.path(), WATERMARK_SCALE + "\n")
            .file(HostPath.PROC_SELF_STATUS.path(), statusOf("1001"))
            .file(HostPath.PROC_STATUS.of(MANAGER_PID), statusOf("1001"))
            .file(HostPath.PROC_CGROUP.of(MANAGER_PID), "0::/temper.slice/user@1001.service\n");
    }

    /// A `/proc/<pid>/status` of uid 1001 with the given supplementary gids, as the kernel spells the line.
    static String statusOf(String groups) {
        return statusOf("1001\t1001\t1001\t1001", groups);
    }

    /// The same with the `Gid:` line spelled as given (its four ids, or what the test makes of it).
    static String statusOf(String gids, String groups) {
        return "Name:\tjava\nUid:\t1001\t1001\t1001\t1001\nGid:\t" + gids + "\nGroups:\t" + groups + " \nThreads:\t4\n";
    }

    private void scriptCommands() {
        commands.on(MAIN_PID, 0, MANAGER_PID + "\n")
                .on(DOCKER_ADJ, 0, "-950\n")
                .on(ID_GROUPS, 0, "temper\n")
                .on(PASSWD_ROW, 0, "temper:x:1001:1001::/home/temper:/bin/bash\n")
                .on(CRONTAB, 1, CRON_REFUSAL)
                .on(DOCKER_SECURITY, 0, ROOTLESS)
                .on(DOCKER_ROOT, 0, TEMPER_ROOT);
    }
}

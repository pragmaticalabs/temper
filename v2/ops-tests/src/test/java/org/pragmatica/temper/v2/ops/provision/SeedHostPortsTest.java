package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;


/// W-P1 (the sysctl drop-in, applied), W-P2 (the unit drop-in naming the wrapper; the wrapper is LIB code the installer puts in place, checked here and never written) and the invariant
/// (C-R1-TC-PORTS-2): the host's outgoing range and docker's child-namespace range are disjoint, read as they are after the apply; an overlap is rc 3 and no ledger line.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostPortsTest {
    private static final String CONF = "etc/sysctl.d/90-temper-ports.conf";
    private static final String WRAPPER = SeedHostFixture.WRAPPER;
    private static final String DROPIN = "etc/systemd/user/temper-docker.service.d/dockerd.conf";

    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    private void liveDocker(String childRange) throws Exception {
        fx.plant("run/user/" + SeedHostFixture.UID_T + "/dockerd-rootless/child_pid", "4242\n");
        Files.writeString(work.resolve("child.range"), childRange + "\n");
    }

    @Test
    void theRowsCarryTheRangesAndTheDropInNamesTheWrapper() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(fx.root.resolve(CONF))).isEqualTo("net.ipv4.ip_local_port_range = 49152 60999\n");
        assertThat(Files.readString(fx.root.resolve(DROPIN))).isEqualTo("[Service]\nEnvironment=DOCKERD=/usr/local/lib/temper-v2/lib/dockerd-narrow\n"
                + "Environment=PATH=/usr/local/lib/temper-v2/lib/busctl-shim:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\n");
    }

    @Test
    void aDropInWrittenBeforeTheShimLineIsRestoredNotRefused() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.reboot();

        var dropin = fx.root.resolve(DROPIN);
        Files.setPosixFilePermissions(dropin, PosixFilePermissions.fromString("rw-r--r--"));
        Files.writeString(dropin, "[Service]\nEnvironment=DOCKERD=/usr/local/lib/temper-v2/lib/dockerd-narrow\n");
        fx.tighten();

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(Files.readString(dropin)).contains("Environment=PATH=/usr/local/lib/temper-v2/lib/busctl-shim:");
    }

    @Test
    void aStockHostWithASymlinkedXdgUserDirectoryIsSeededAtTheRealSystemdPath() throws Exception {
        assertThat(Files.isSymbolicLink(fx.root.resolve("etc/xdg/systemd/user"))).as("<<the fixture models the stock host>>").isTrue();

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(fx.root.resolve(DROPIN)).isRegularFile();
        assertThat(Files.isSymbolicLink(fx.root.resolve(DROPIN))).isFalse();
        assertThat(fx.root.resolve("etc/systemd/user/temper-docker.service.d")).isDirectory();
        assertThat(Files.isSymbolicLink(fx.root.resolve("etc/systemd/user/temper-docker.service.d"))).isFalse();
    }

    @Test
    void theWrapperIsARepoFileOfTheLibTree() throws Exception {
        var repoFile = SeedHostFixture.ROOT_IO.resolveSibling("dockerd-narrow");

        assertThat(repoFile).exists();
        assertThat(Files.readString(repoFile)).startsWith("#!/bin/sh").contains("sysctl -w net.ipv4.ip_local_port_range=\"32768 49151\"").contains("exec dockerd \"$@\"");
        assertThat(Files.isExecutable(repoFile)).isTrue();
    }

    @Test
    void theSysctlDropInIsAppliedOnceAndNotOnARerun() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(work.resolve("trace.log")).lines().filter(l -> l.startsWith("sysctl -p ")).count()).isEqualTo(1);
        assertThat(Files.readString(work.resolve("host.range"))).isEqualTo("49152 60999\n");
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(work.resolve("trace.log")).lines().filter(l -> l.startsWith("sysctl -p ")).count()).isEqualTo(1);
    }

    @Test
    void aHostRangeThatStaysWideIsRefusedAfterTheApplyWithoutALedgerLine() throws Exception {
        fx.flag("sysctl.stuck");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(5);
        assertThat(out.out()).contains("overlaps").contains("NO ledger line");
        assertThat(fx.ledgerLines()).isEmpty();
    }

    @Test
    void aWideHostRangeIsRefusedOnARerunToo() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        Files.writeString(work.resolve("host.range"), "32768 60999\n");
        fx.flag("sysctl.stuck");

        var before = fx.snapshot();
        var rioLines = fx.rioLines();
        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(5);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void aRunningDockerWithTheOldWideRangeIsRestartedOnce() throws Exception {
        liveDocker("32768 60999");
        Files.writeString(work.resolve("slice.effective"), "temper.slice\n");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isZero();
        assertThat(dockerRestarts()).hasSize(1);
        assertThat(Files.readString(work.resolve("child.range"))).isEqualTo("32768 49151\n");
    }

    @Test
    void aRunningJobOrAgentBlocksTheDockerRestartUnlessMove() throws Exception {
        liveDocker("32768 60999");
        Files.writeString(work.resolve("slice.effective"), "temper.slice\n");
        Files.writeString(work.resolve("jobs.loaded"), "temper-job-7.service loaded active running a job\n");

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
        assertThat(dockerRestarts()).isEmpty();

        var moved = fx.apply("--move");

        assertThat(moved.rc()).as(moved.out()).isZero();
        assertThat(dockerRestarts()).hasSize(1);
    }

    @Test
    void anUnchangedRerunLeavesDockersPidAlone() throws Exception {
        liveDocker("32768 49151");
        assertThat(fx.apply().rc()).isZero();
        Files.writeString(work.resolve("docker.pid"), "7777\n");
        fx.flag("agent.active");

        var again = fx.apply();

        assertThat(again.rc()).as(again.out()).isZero();
        assertThat(dockerRestarts()).isEmpty();
        assertThat(Files.readString(work.resolve("docker.pid"))).isEqualTo("7777\n");
    }

    @Test
    void aRunningDockerWithTheNarrowRangeIsAccepted() throws Exception {
        liveDocker("32768 49151");

        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(work.resolve("trace.log"))).contains("nsenter -t 4242 -U -n --preserve-credentials sysctl -n net.ipv4.ip_local_port_range");
    }

    @Test
    void rangesThatTouchAtOnePortOverlap() throws Exception {
        Files.writeString(work.resolve("host.range"), "30000 32768\n");
        fx.flag("sysctl.stuck");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(5);
        assertThat(out.out()).contains("overlaps");
    }

    @Test
    void anUnreadableRangeIsRefusedNotAssumedDisjoint() throws Exception {
        liveDocker("not a range");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
    }

    @Test
    void theDropInsAreWrittenByRootIoAndTheWrapperNeverWritten() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.writeCalls(0)).anyMatch(c -> c.startsWith("write --mode 0644 ") && c.endsWith("/etc/sysctl.d/90-temper-ports.conf"))
                                    .anyMatch(c -> c.startsWith("write --mode 0644 ") && c.endsWith("/etc/systemd/user/temper-docker.service.d/dockerd.conf"))
                                    .noneMatch(c -> c.contains("dockerd-narrow"));
    }

    @Test
    void aLibWithoutTheWrapperIsRefused() throws Exception {
        Files.delete(fx.root.resolve(WRAPPER));

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    @Test
    void aWrapperThatIsNotRoots0755IsRefused() throws Exception {
        Files.setPosixFilePermissions(fx.root.resolve(WRAPPER), PosixFilePermissions.fromString("rwx------"));

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
        Files.setPosixFilePermissions(fx.root.resolve(WRAPPER), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertThat(fx.apply().rc()).isZero();
    }

    @Test
    void unseedTakesBackTheTwoRowsAndLeavesTheWrapper() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        fx.reboot();
        assertThat(fx.unseed().rc()).isZero();

        for (var p : new String[] {CONF, DROPIN}) {
            assertThat(Files.exists(fx.root.resolve(p))).as(p).isFalse();
        }

        assertThat(Files.exists(fx.root.resolve(WRAPPER))).isTrue();
    }

    private java.util.List<String> dockerRestarts() throws Exception {
        return fx.systemctlCalls().stream().filter(l -> l.contains(" restart temper-docker")).toList();
    }
}

package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// W-P1 (the sysctl drop-in, applied), W-P2 (the wrapper and the unit drop-in, root-owned so uid temper cannot widen its own range) and the invariant between them
/// (C-R1-TC-PORTS-2): the host's outgoing range and docker's child-namespace range are disjoint, read as they are after the apply; an overlap is rc 3 and no ledger line.
class SeedHostPortsTest {
    private static final String CONF = "etc/sysctl.d/90-temper-ports.conf";
    private static final String WRAPPER = "usr/local/lib/temper-v2/dockerd-narrow";
    private static final String DROPIN = "etc/xdg/systemd/user/temper-docker.service.d/dockerd.conf";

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
    void theRowsCarryTheRangesTheWrapperAndTheDropIn() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(fx.root.resolve(CONF))).isEqualTo("net.ipv4.ip_local_port_range = 49152 60999\n");
        assertThat(Files.readString(fx.root.resolve(WRAPPER))).contains("sysctl -w net.ipv4.ip_local_port_range=\"32768 49151\"").contains("exec dockerd \"$@\"");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve(WRAPPER)))).isEqualTo("rwxr-xr-x");
        assertThat(Files.readString(fx.root.resolve(DROPIN))).isEqualTo("[Service]\nEnvironment=DOCKERD=/usr/local/lib/temper-v2/dockerd-narrow\n");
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

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).contains("overlaps").contains("NO ledger line");
        assertThat(fx.ledgerLines()).isEmpty();
    }

    @Test
    void aWideHostRangeIsRefusedOnARerunToo() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        Files.writeString(work.resolve("host.range"), "32768 60999\n");

        var before = fx.snapshot();
        var rioLines = fx.rioLines();
        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(fx.snapshot()).isEqualTo(before);
        assertThat(fx.writeCalls(rioLines)).isEmpty();
    }

    @Test
    void aRunningDockerWithTheOldWideRangeIsRefused() throws Exception {
        liveDocker("32768 60999");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
        assertThat(out.out()).contains("docker's range in its namespace");
        assertThat(fx.ledgerLines()).isEmpty();
    }

    @Test
    void aRunningDockerWithTheNarrowRangeIsAccepted() throws Exception {
        liveDocker("32768 49151");

        assertThat(fx.apply().rc()).isZero();
        assertThat(Files.readString(work.resolve("trace.log"))).contains("nsenter -t 4242 -U -n --preserve-credentials sysctl -n net.ipv4.ip_local_port_range");
    }

    @Test
    void rangesThatTouchAtOnePortOverlap() throws Exception {
        liveDocker("32768 49152");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
    }

    @Test
    void anUnreadableRangeIsRefusedNotAssumedDisjoint() throws Exception {
        liveDocker("not a range");

        var out = fx.apply();

        assertThat(out.rc()).as(out.out()).isEqualTo(3);
    }

    @Test
    void theWrapperAndTheDropInAreWrittenByRootIoOnly() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.writeCalls(0)).anyMatch(c -> c.startsWith("write --mode 0755 ") && c.endsWith("/usr/local/lib/temper-v2/dockerd-narrow"))
                                    .anyMatch(c -> c.startsWith("write --mode 0644 ") && c.endsWith("/etc/sysctl.d/90-temper-ports.conf"))
                                    .anyMatch(c -> c.startsWith("write --mode 0644 ") && c.endsWith("/etc/xdg/systemd/user/temper-docker.service.d/dockerd.conf"));
        assertThat(fx.dropLines().stream().filter(l -> l.contains("temper-v2") || l.contains("sysctl"))).isEmpty();
    }

    @Test
    void aForeignWrapperIsRefusedAndLeftAsItIs() throws Exception {
        fx.plant(WRAPPER, "#!/bin/sh\nexec dockerd --insecure\n");
        Files.setPosixFilePermissions(fx.root.resolve(WRAPPER), PosixFilePermissions.fromString("rwxr-xr-x"));

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }

    @Test
    void unseedTakesBackAllThreeRows() throws Exception {
        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.unseed().rc()).isZero();

        for (var p : new String[] {CONF, WRAPPER, DROPIN}) {
            assertThat(Files.exists(fx.root.resolve(p))).as(p).isFalse();
        }
    }
}

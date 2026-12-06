package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.memory.CgroupMount;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// N1 (C-F216-1), LEVEL B: the agent reads `memory.events` as the hierarchical counters; a cgroup2 mount carrying `memory_localevents`
/// makes that file count the cgroup alone, so the window would miss a descendant's OOM kill. The boot check refuses, naming the option,
/// on that mount and on a mountinfo that cannot confirm the mount is clean (no cgroup2 line, unreadable, absent, malformed).
class CgroupMountTest {
    private static String refusal(FakeHost host) {
        return CgroupMount.checked(host.files()).fold(cause -> cause.message(), _ -> "ACCEPTED");
    }

    private static FakeHost mountinfo(Path root, String text) {
        return FakeHost.under(root).file(HostPath.PROC_SELF_MOUNTINFO.path(), text);
    }

    @Test
    void aCleanCgroup2Mount_isAccepted(@TempDir Path root) {
        assertThat(refusal(mountinfo(root, MountFixture.CLEAN))).isEqualTo("ACCEPTED");
    }

    @Test
    void aCgroup2MountCarryingMemoryLocalevents_isRefusedNamingTheOption(@TempDir Path root) {
        assertThat(refusal(mountinfo(root, MountFixture.LOCAL_EVENTS))).contains("memory_localevents");
    }

    @Test
    void oneOfTwoCgroup2MountsCarryingTheOption_isRefused(@TempDir Path root) {
        var text = MountFixture.CLEAN + "31 25 0:28 / /other rw - cgroup2 cgroup2 rw,memory_localevents\n";

        assertThat(refusal(mountinfo(root, text))).contains("memory_localevents");
    }

    @Test
    void anOptionThatOnlyContainsTheName_isNotTheOption(@TempDir Path root) {
        var text = "30 25 0:27 / /sys/fs/cgroup rw - cgroup2 cgroup2 rw,memory_localevents_not\n";

        assertThat(refusal(mountinfo(root, text))).isEqualTo("ACCEPTED");
    }

    @Test
    void theOptionOnAnotherFilesystemType_isNotTheCgroup2Mount(@TempDir Path root) {
        var text = MountFixture.CLEAN + "40 25 0:30 / /mnt rw - tmpfs tmpfs rw,memory_localevents\n";

        assertThat(refusal(mountinfo(root, text))).isEqualTo("ACCEPTED");
    }

    @Test
    void noCgroup2Line_isRefusedNamingTheOption(@TempDir Path root) {
        var text = "25 1 8:1 / / rw - ext4 /dev/sda1 rw\n";

        assertThat(refusal(mountinfo(root, text))).contains("memory_localevents");
    }

    @Test
    void anUnreadableMountinfo_isRefusedNamingTheOption(@TempDir Path root) {
        assertThat(refusal(FakeHost.under(root).unreadable(HostPath.PROC_SELF_MOUNTINFO.path()))).contains("memory_localevents");
    }

    @Test
    void anAbsentMountinfo_isRefusedNamingTheOption(@TempDir Path root) {
        assertThat(refusal(FakeHost.under(root))).contains("memory_localevents");
    }

    @Test
    void aMalformedMountinfo_isRefusedNamingTheOption(@TempDir Path root) {
        assertThat(refusal(mountinfo(root, "garbage\n"))).contains("memory_localevents");
    }
}

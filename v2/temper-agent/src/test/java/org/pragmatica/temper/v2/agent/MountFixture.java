package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.seam.HostPath;

/// A host root whose `/proc/self/mountinfo` is the given text: what `AgentMain.assemble` reads before it builds anything, and whose
/// `/proc/self/cgroup` is the agent's own place (`AgentCgroup`, read at assemble too): a unit directly in the queue's slice unless a test says otherwise.
final class MountFixture {
    /// The root mount and a cgroup2 mount as a systemd host writes them (`nsdelegate`, `memory_recursiveprot`, no `memory_localevents`).
    static final String CLEAN = "25 1 8:1 / / rw,relatime shared:1 - ext4 /dev/sda1 rw,errors=remount-ro\n"
                                + "30 25 0:27 / /sys/fs/cgroup rw,nosuid,nodev,noexec,relatime shared:9 - cgroup2 cgroup2 rw,nsdelegate,memory_recursiveprot\n";
    /// The same host remounted with `memory_localevents`: `memory.events` would count each cgroup alone.
    static final String LOCAL_EVENTS = "25 1 8:1 / / rw,relatime shared:1 - ext4 /dev/sda1 rw,errors=remount-ro\n"
                                       + "30 25 0:27 / /sys/fs/cgroup rw,nosuid,nodev,noexec,relatime shared:9 - cgroup2 cgroup2 rw,nsdelegate,memory_localevents,memory_recursiveprot\n";

    /// The agent's `/proc/self/cgroup` of a host that placed its unit directly in the queue's slice.
    static final String IN_QUEUE = "0::/temper.slice/temper-agent.service\n";

    private MountFixture() {}

    /// The host root `root` with a clean cgroup2 mount.
    static Path clean(Path root) {
        return with(root, CLEAN);
    }

    /// The host root `root` whose mountinfo is `text`.
    static Path with(Path root, String text) {
        return with(root, text, IN_QUEUE);
    }

    /// The host root `root` whose mountinfo is `text` and whose `/proc/self/cgroup` is `cgroup`.
    static Path with(Path root, String text, String cgroup) {
        var file = root.resolve(HostPath.PROC_SELF_MOUNTINFO.path().substring(1));
        var own = root.resolve(HostPath.PROC_SELF_CGROUP.path().substring(1));

        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
            Files.writeString(own, cgroup);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return root;
    }
}

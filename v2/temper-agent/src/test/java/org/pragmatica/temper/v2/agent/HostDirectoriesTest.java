package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HostDirectories;

import static org.assertj.core.api.Assertions.assertThat;

/// The directory seam's production adapter: the sub-directories under a root, as the cgroup tree lists its children.
class HostDirectoriesTest {
    @Test
    void onlyDirectoriesAreListedSortedByName(@TempDir Path root) {
        FakeHost.under(root).file("/sys/fs/cgroup/user.slice/memory.events", "x").file("/sys/fs/cgroup/init.scope/a", "x")
                .file("/sys/fs/cgroup/cgroup.procs", "");

        var names = HostDirectories.rootedDirectories(root).subdirectories("/sys/fs/cgroup").unwrap();

        assertThat(names).containsExactly("init.scope", "user.slice");
    }

    @Test
    void aDirectoryThatIsNotThereIsAFailure(@TempDir Path root) {
        assertThat(HostDirectories.rootedDirectories(root).subdirectories("/sys/fs/cgroup").isFailure()).isTrue();
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(HostDirectories.rootedDirectories(root).subdirectories("/../outside").isFailure()).isTrue();
    }
}

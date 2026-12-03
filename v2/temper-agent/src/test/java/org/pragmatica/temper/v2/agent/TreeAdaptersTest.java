package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.TreeAdapters;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// The directory-listing seam's production adapter: the sub-directories under a root, sorted, files not listed.
class TreeAdaptersTest {
    @Test
    void onlyDirectoriesAreListedAndSorted(@TempDir Path root) {
        FakeHost.under(root)
                .file(HostPath.CGROUP_MEMORY_MAX.in("b.slice").unwrap(), "1")
                .file(HostPath.CGROUP_MEMORY_MAX.in("a.slice").unwrap(), "1")
                .file(HostPath.CGROUP_ROOT.path() + "/cgroup.procs", "");

        assertThat(TreeAdapters.rootedTree(root).children(HostPath.CGROUP_ROOT.path()).unwrap()).containsExactly("a.slice", "b.slice");
    }

    @Test
    void aDirectoryWithoutChildrenListsNothing(@TempDir Path root) {
        FakeHost.under(root).file(HostPath.CGROUP_MEMORY_MAX.in("a.slice").unwrap(), "1");

        assertThat(TreeAdapters.rootedTree(root).children(HostPath.CGROUP_DIR.in("a.slice").unwrap()).unwrap()).isEmpty();
    }

    @Test
    void aDirectoryThatIsNotThereIsAFailure(@TempDir Path root) {
        assertThat(TreeAdapters.rootedTree(root).children(HostPath.CGROUP_DIR.in("none").unwrap()).isFailure()).isTrue();
    }

    @Test
    void aFileIsNotListedAsADirectory(@TempDir Path root) {
        FakeHost.under(root).file(HostPath.ROOT_MEMORY_STAT.path(), "1");

        assertThat(TreeAdapters.rootedTree(root).children(HostPath.ROOT_MEMORY_STAT.path()).isFailure()).isTrue();
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(TreeAdapters.rootedTree(root).children("/../outside").isFailure()).isTrue();
    }
}

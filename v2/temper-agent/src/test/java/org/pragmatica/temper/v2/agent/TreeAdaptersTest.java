package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.TreeAdapters;

import static org.assertj.core.api.Assertions.assertThat;

/// The directory-listing seam's production adapter: the sub-directories under a root, sorted, files not listed.
class TreeAdaptersTest {
    @Test
    void onlyDirectoriesAreListedAndSorted(@TempDir Path root) {
        FakeHost.under(root)
                .file("/sys/fs/cgroup/b.slice/memory.max", "1")
                .file("/sys/fs/cgroup/a.slice/memory.max", "1")
                .file("/sys/fs/cgroup/cgroup.procs", "");

        assertThat(TreeAdapters.rootedTree(root).children("/sys/fs/cgroup").unwrap()).containsExactly("a.slice", "b.slice");
    }

    @Test
    void aDirectoryWithoutChildrenListsNothing(@TempDir Path root) {
        FakeHost.under(root).file("/sys/fs/cgroup/a.slice/memory.max", "1");

        assertThat(TreeAdapters.rootedTree(root).children("/sys/fs/cgroup/a.slice").unwrap()).isEmpty();
    }

    @Test
    void aDirectoryThatIsNotThereIsAFailure(@TempDir Path root) {
        assertThat(TreeAdapters.rootedTree(root).children("/sys/fs/cgroup/none").isFailure()).isTrue();
    }

    @Test
    void aFileIsNotListedAsADirectory(@TempDir Path root) {
        FakeHost.under(root).file("/sys/fs/cgroup/memory.max", "1");

        assertThat(TreeAdapters.rootedTree(root).children("/sys/fs/cgroup/memory.max").isFailure()).isTrue();
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(TreeAdapters.rootedTree(root).children("/../outside").isFailure()).isTrue();
    }
}

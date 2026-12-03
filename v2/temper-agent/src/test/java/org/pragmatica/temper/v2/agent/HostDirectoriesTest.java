package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.adapter.HostDirectories;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.pragmatica.temper.v2.agent.DeniedHost.denied;
import static org.pragmatica.temper.v2.agent.DeniedHost.message;
import static org.assertj.core.api.Assertions.assertThat;


/// The directory seam's production adapter: the sub-directories under a root, as the cgroup tree lists its children. The
/// adapter takes any host path (the window passes the cgroup root), so these cases use a neutral one. The listing is
/// three-way (C-S2-HOSTREAD M2): listed, `Absent` only when the host answers no such directory, `Unreadable` otherwise.
class HostDirectoriesTest {
    private static final String TREE = "/tree";

    @Test
    void onlyDirectoriesAreListedSortedByName(@TempDir Path root) {
        FakeHost.under(root)
                .file(TREE + "/user.slice/memory.events", "x")
                .file(TREE + "/init.scope/a", "x")
                .file(TREE + "/cgroup.procs", "");
        var names = HostDirectories.rootedDirectories(root).subdirectories(TREE).unwrap();

        assertThat(names).containsExactly("init.scope", "user.slice");
    }

    @Test
    void aDirectoryThatIsNotThereIsAbsent(@TempDir Path root) {
        var listed = HostDirectories.rootedDirectories(root).subdirectories(TREE);

        assertThat(listed.isFailure()).isTrue();
        assertThat(message(listed)).startsWith("No such host file: " + TREE);
    }

    @Test
    void aDirectoryThatCannotBeListedIsUnreadableNotAbsent(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/user.slice/a", "x");
        var tree = root.resolve("." + TREE);
        var listed = denied(tree,
                            tree.resolve("user.slice"),
                            () -> HostDirectories.rootedDirectories(root).subdirectories(TREE));

        assertThat(listed.isFailure()).isTrue();
        assertThat(message(listed)).startsWith("Cannot read " + TREE);
    }

    @Test
    void aDirectoryUnderOneThatCannotBeEnteredIsUnreadableNotAbsent(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/below/user.slice/a", "x");
        var tree = root.resolve("." + TREE);
        var listed = denied(tree,
                            tree.resolve("below"),
                            () -> HostDirectories.rootedDirectories(root).subdirectories(TREE + "/below"));

        assertThat(listed.isFailure()).isTrue();
        assertThat(message(listed)).startsWith("Cannot read " + TREE + "/below");
    }

    @Test
    void aFileWhereTheDirectoryShouldBeIsUnreadableNotAbsent(@TempDir Path root) {
        FakeHost.under(root).file(TREE, "not a directory");
        var listed = HostDirectories.rootedDirectories(root).subdirectories(TREE);

        assertThat(message(listed)).startsWith("Cannot read " + TREE);
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(HostDirectories.rootedDirectories(root).subdirectories("/../outside").isFailure()).isTrue();
    }
}

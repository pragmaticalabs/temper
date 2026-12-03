package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.IntStream;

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
    void manyNamesComeBackSortedWhateverOrderTheHostListsThem(@TempDir Path root) {
        var host = FakeHost.under(root);
        var expected = IntStream.range(0, 30).mapToObj(index -> String.format("unit-%02d.service", index)).toList();

        expected.forEach(name -> host.file(TREE + "/" + name + "/a", "x"));
        assertThat(HostDirectories.rootedDirectories(root).subdirectories(TREE).unwrap()).containsExactlyElementsOf(expected);
    }

    @Test
    void aChildThatIsGoneWhenItIsReadIsNotListed(@TempDir Path root) throws IOException {
        FakeHost.under(root).file(TREE + "/alive.slice/a", "x");
        Files.createSymbolicLink(root.resolve("." + TREE + "/gone.slice"), root.resolve("nowhere"));
        assertThat(HostDirectories.rootedDirectories(root).subdirectories(TREE).unwrap()).containsExactly("alive.slice");
    }

    @Test
    void aChildThatCannotBeReadForAnyOtherReasonFailsTheListingNotSkipped(@TempDir Path root) throws IOException {
        FakeHost.under(root).file(TREE + "/alive.slice/a", "x");
        Files.createSymbolicLink(root.resolve("." + TREE + "/loop.slice"), Path.of("loop.slice"));
        var listed = HostDirectories.rootedDirectories(root).subdirectories(TREE);

        assertThat(message(listed)).startsWith("Cannot read " + TREE + "/loop.slice");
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

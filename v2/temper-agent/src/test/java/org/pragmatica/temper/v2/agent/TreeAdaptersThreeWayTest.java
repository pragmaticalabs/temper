package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.function.Supplier;

import com.sun.management.UnixOperatingSystemMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.TreeAdapters;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// C-S2-HOSTREAD M2 for the directory listing: a listing ends as the names (read), `Absent` (the host answered no such file or
/// directory) or `Unreadable` (every other way it can end, a directory that cannot be seen included). "Cannot see" never reads as
/// absent, and an entry that cannot be examined is never quietly left out of the listing (`File.isDirectory` answers `false` for
/// it). The adapter is generic over the path, so these tests use a path of their own, not a host path.
class TreeAdaptersThreeWayTest {
    private static final String TREE = "/tree";

    private static Path onDisk(Path root, String hostPath) {
        return root.resolve("." + hostPath);
    }

    private static String how(Result<List<String>> result) {
        return result.fold(cause -> cause.getClass().getSimpleName(), names -> "listed " + names);
    }

    /// Runs the action with the directory's permissions as given; skipped where the denial does not bite (root, an ACL).
    private static <T> T withMode(Path dir, String mode, Path probe, Supplier<T> action) {
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString(mode));
            assumeTrue(denialBites(probe), "mode " + mode + " does not stop this user from reading " + probe);
            return action.get();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            restore(dir);
        }
    }

    private static boolean denialBites(Path probe) {
        try {
            Files.readAttributes(probe, BasicFileAttributes.class);
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static void restore(Path dir) {
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aDirectoryThatIsNotThereIsAbsent(@TempDir Path root) {
        assertThat(how(TreeAdapters.rootedTree(root).children(TREE))).isEqualTo("Absent");
    }

    @Test
    void aDirectoryUnderOneThatCannotBeEnteredIsUnreadableNeverAbsent(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/inner/leaf", "1");
        var inner = onDisk(root, TREE + "/inner");

        var listed = withMode(onDisk(root, TREE), "---------", inner, () -> TreeAdapters.rootedTree(root).children(TREE + "/inner"));

        assertThat(how(listed)).isEqualTo("Unreadable");
    }

    @Test
    void aDirectoryThatCannotBeListedIsUnreadableNeverEmpty(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/leaf", "1");
        var leaf = onDisk(root, TREE + "/leaf");

        var listed = withMode(onDisk(root, TREE), "---------", leaf, () -> TreeAdapters.rootedTree(root).children(TREE));

        assertThat(how(listed)).isEqualTo("Unreadable");
    }

    @Test
    void anEntryThatCannotBeExaminedIsUnreadableNeverLeftOut(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/child/leaf", "1");
        var child = onDisk(root, TREE + "/child");

        var listed = withMode(onDisk(root, TREE), "r--------", child, () -> TreeAdapters.rootedTree(root).children(TREE));

        assertThat(how(listed)).isEqualTo("Unreadable");
    }

    @Test
    void aFileWhereADirectoryIsExpectedIsUnreadable(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/leaf", "1");

        assertThat(how(TreeAdapters.rootedTree(root).children(TREE + "/leaf"))).isEqualTo("Unreadable");
    }

    @Test
    void aReadableDirectoryListsItsDirectoriesSorted(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/b/leaf", "1").file(TREE + "/a/leaf", "1").file(TREE + "/file", "1");

        assertThat(how(TreeAdapters.rootedTree(root).children(TREE))).isEqualTo("listed [a, b]");
    }

    @Test
    void anEntryThatIsADanglingLinkIsUnreadableNeverTheDirectoryAbsent(@TempDir Path root) throws IOException {
        FakeHost.under(root).file(TREE + "/child/leaf", "1");
        Files.createSymbolicLink(onDisk(root, TREE + "/dangling"), root.resolve("nowhere"));

        assertThat(how(TreeAdapters.rootedTree(root).children(TREE))).isEqualTo("Unreadable");
    }

    /// An examination that finds the entry named `gone` no longer there, whether it follows links or not (the entry itself is
    /// removed, which is what a cgroup removed between the listing and the examination is).
    private static Result<BasicFileAttributes> examined(Path entry, Fn1<HostError, Throwable> failure, LinkOption... options) {
        return entry.getFileName().toString().equals("gone")
               ? Result.lift(failure, () -> removed(entry))
               : HostAdapters.attributes(entry, failure, options);
    }

    private static BasicFileAttributes removed(Path entry) throws IOException {
        throw new NoSuchFileException(entry.toString());
    }

    @Test
    void anEntryRemovedBetweenTheListingAndTheExaminationIsLeftOutQuietly(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/kept/leaf", "1").file(TREE + "/gone/leaf", "1");

        assertThat(how(TreeAdapters.rootedTree(root, TreeAdaptersThreeWayTest::examined).children(TREE))).isEqualTo("listed [kept]");
    }

    @Test
    void directoriesAreSortedWhateverOrderTheHostListsThem(@TempDir Path root) {
        var host = FakeHost.under(root);

        for (var name : List.of("m", "c", "x", "a", "q", "f", "z", "b", "k", "d")) {
            host.file(TREE + "/" + name + "/leaf", "1");
        }

        assertThat(TreeAdapters.rootedTree(root).children(TREE).unwrap()).containsExactly("a", "b", "c", "d", "f", "k", "m", "q", "x", "z");
    }

    /// The directory stream is closed after every listing: thousands of listings leave the process's open descriptors where they were.
    @Test
    void aListingClosesItsDirectoryStream(@TempDir Path root) {
        FakeHost.under(root).file(TREE + "/a/leaf", "1");
        var tree = TreeAdapters.rootedTree(root);
        var before = openDescriptors();

        for (var poll = 0; poll < 3000; poll++) {
            tree.children(TREE);
        }

        assertThat(openDescriptors() - before).isLessThan(100);
    }

    private static long openDescriptors() {
        var os = (UnixOperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

        return os.getOpenFileDescriptorCount();
    }
}

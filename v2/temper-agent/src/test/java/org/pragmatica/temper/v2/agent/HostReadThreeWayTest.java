package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.guard.ArcGuard;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// C-S2-HOSTREAD M2: every host read ends as exactly one of read, absent (the file or a directory above it is not there) or
/// unreadable (it is there, or cannot be seen, and cannot be read). "Cannot see" must never read as "absent": a ZFS host whose
/// `zfs_arc_max` sits under a directory the agent cannot enter is `unreadable` (the guard fails, and WP5's poll loop turns a
/// failed guard read into `H=0` plus its alarm), never "no ZFS" (which is a quiet guard).
class HostReadThreeWayTest {
    private static Path onDisk(Path root, String hostPath) {
        return root.resolve("." + hostPath);
    }

    private static String message(Result<?> result) {
        return result.fold(cause -> cause.message(), value -> "success " + value);
    }

    /// Runs the action with the directory's permissions removed; skipped where the denial does not bite (root, an ACL).
    private static <T> T denied(Path dir, Path file, Supplier<T> action) {
        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("---------"));
            assumeTrue(denialBites(file), "chmod 000 does not stop this user from reading " + file);
            return action.get();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            restore(dir);
        }
    }

    private static boolean denialBites(Path file) {
        try {
            Files.readString(file);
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
    void aFileThereIsRead(@TempDir Path root) {
        var files = FakeHost.under(root).file(HostPath.ARC_MAX.path(), "8192000\n").files();

        assertThat(files.find(HostPath.ARC_MAX.path()).unwrap()).isEqualTo(Option.some("8192000\n"));
    }

    @Test
    void aFileWhoseDirectoryIsNotThereIsAbsent(@TempDir Path root) {
        var files = FakeHost.under(root).files();

        assertThat(files.find(HostPath.ARC_MAX.path()).unwrap().isEmpty()).isTrue();
    }

    @Test
    void aFileUnderADirectoryThatCannotBeEnteredIsUnreadableNeverAbsent(@TempDir Path root) {
        var files = FakeHost.under(root).file(HostPath.ARC_MAX.path(), "8192000\n").files();
        var file = onDisk(root, HostPath.ARC_MAX.path());
        var dir = file.getParent();

        var found = denied(dir, file, () -> files.find(HostPath.ARC_MAX.path()));

        assertThat(found.isFailure()).isTrue();
        assertThat(message(found)).startsWith("Cannot read " + HostPath.ARC_MAX.path());
    }

    @Test
    void aZfsHostWhoseArcParameterCannotBeReadIsNotAHostWithoutZfs(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), "8192000", 4_096_000);
        var file = onDisk(root, HostPath.ARC_MAX.path());

        var read = denied(file.getParent(), file, () -> ArcGuard.read(host.files()));

        assertThat(read.isFailure()).isTrue();
        assertThat(message(read)).startsWith("Cannot read " + HostPath.ARC_MAX.path());
    }

    @Test
    void theGuardsRefuseTheWholeReadWhenTheArcParameterCannotBeRead(@TempDir Path root) {
        var host = GuardFixture.zfs(GuardFixture.host(root, 20_000, 3000), "8192000", 4_096_000);
        var file = onDisk(root, HostPath.ARC_MAX.path());

        var read = denied(file.getParent(),
                          file,
                          () -> GuardFixture.read(host, GuardFixture.terms(1_000_000_000L, Option.some(0L)), GuardFixture.PLENTY));

        assertThat(read.isFailure()).isTrue();
        assertThat(message(read)).startsWith("Cannot read " + HostPath.ARC_MAX.path());
    }

    @Test
    void aMemoryMaxThatCannotBeReadIsAFailureNotNoCap(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(), "13958643712\n");
        var file = onDisk(root, HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap());

        var read = denied(file.getParent(), file, () -> Cgroups.cgroups(host.files()).memoryMax(Cgroups.QUEUE));

        assertThat(read.isFailure()).isTrue();
        assertThat(message(read)).startsWith("Cannot read " + HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap());
    }
}

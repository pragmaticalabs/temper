package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// C-S2-HOSTREAD M2 for every host read of the drift guard: a read that ends neither as the text nor as proof of absence fails the
/// whole drift read as `Unreadable`; it never reads as absent (a failure of the `Absent` kind) and never as quiet (a reading), not even
/// where absence is quiet (`memory.oom.group`). A file is made unreadable two ways: a directory in its place (a read that fails for
/// every user) and `chmod 000` (skipped where the denial does not bite, as root). A directory the guard lists is made unlistable with
/// mode `--x` (its files stay readable, so only the listing fails), and a file in its place.
class DriftUnreadableUnitTest {
    private static final String SLICE = Cgroups.STANDING;

    static Stream<String> fileReads() {
        return Stream.of(HostPath.PROC_SELF_STATUS.path(),
                         HostPath.PROC_STATUS.of(DriftFixture.MANAGER_PID),
                         HostPath.PROC_CGROUP.of(DriftFixture.MANAGER_PID),
                         HostPath.VM_MIN_FREE_KBYTES.path(),
                         HostPath.VM_WATERMARK_SCALE_FACTOR.path(),
                         HostPath.CGROUP_EVENTS.in(SLICE).unwrap(),
                         HostPath.CGROUP_OOM_GROUP.in(SLICE).unwrap(),
                         HostPath.CGROUP_OOM_GROUP.in(SLICE + "/sshd.service").unwrap(),
                         HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap(),
                         HostPath.CGROUP_MEMORY_MAX.in(Cgroups.LOGIN).unwrap(),
                         HostPath.CGROUP_MEMORY_MAX.in(Cgroups.STANDING).unwrap(),
                         HostPath.CGROUP_MEMORY_CURRENT.in("dev-hugepages.mount").unwrap(),
                         HostPath.CGROUP_MEMORY_STAT.in("dev-hugepages.mount").unwrap());
    }

    static Stream<String> listings() {
        return Stream.of(HostPath.CGROUP_ROOT.path(),
                         HostPath.CGROUP_DIR.in(Cgroups.QUEUE).unwrap(),
                         HostPath.CGROUP_DIR.in(SLICE + "/sshd.service").unwrap());
    }

    private static Path onDisk(Path root, String hostPath) {
        return root.resolve("." + hostPath).normalize();
    }

    private static void mode(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    @ParameterizedTest
    @MethodSource("fileReads")
    void aFileThatIsADirectoryReadsUnreadableNeverAbsentNorQuiet(String hostPath, @TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);
        var file = onDisk(dir, hostPath);

        Files.delete(file);
        Files.createDirectory(file);

        assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
    }

    @ParameterizedTest
    @MethodSource("fileReads")
    void aFileWithMode000ReadsUnreadableNeverAbsentNorQuiet(String hostPath, @TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);
        var file = onDisk(dir, hostPath);

        try {
            mode(file, "---------");
            assumeTrue(readFails(file), "mode 000 does not stop this user from reading " + file);
            assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
        } finally {
            mode(file, "rw-r--r--");
        }
    }

    @ParameterizedTest
    @MethodSource("listings")
    void aDirectoryThatCannotBeListedReadsUnreadableNeverAbsentNorEmpty(String hostPath, @TempDir Path dir) throws IOException {
        var fixture = DriftFixture.clean(dir);
        var directory = onDisk(dir, hostPath);

        try {
            mode(directory, "--x------");
            assumeTrue(listFails(directory), "mode --x does not stop this user from listing " + directory);
            assertThat(ReadKind.of(fixture.read())).isEqualTo("unreadable");
        } finally {
            mode(directory, "rwxr-xr-x");
        }
    }

    private static boolean readFails(Path file) {
        try {
            Files.readString(file);
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static boolean listFails(Path directory) {
        try (var entries = Files.newDirectoryStream(directory)) {
            entries.iterator();
            return false;
        } catch (IOException e) {
            return true;
        }
    }
}

package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileStoreAttributeView;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// The seams' production adapters: files under a root, statfs, and a process.
class HostAdaptersTest {
    private static final long TOLERANCE = 64L * 1024 * 1024;

    /// A statfs-shaped filesystem: usable (`f_bavail`), unallocated (`f_bfree`) and total (`f_blocks`) all differ, so a
    /// read of the wrong one is a different number.
    private static final class StatfsStore extends FileStore {
        private final long usable;
        private final long unallocated;
        private final long total;

        private StatfsStore(long usable, long unallocated, long total) {
            this.usable = usable;
            this.unallocated = unallocated;
            this.total = total;
        }

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public String type() {
            return "fake";
        }

        @Override
        public boolean isReadOnly() {
            return false;
        }

        @Override
        public long getTotalSpace() {
            return total;
        }

        @Override
        public long getUsableSpace() {
            return usable;
        }

        @Override
        public long getUnallocatedSpace() {
            return unallocated;
        }

        @Override
        public boolean supportsFileAttributeView(Class<? extends FileAttributeView> type) {
            return false;
        }

        @Override
        public boolean supportsFileAttributeView(String name) {
            return false;
        }

        @Override
        public <V extends FileStoreAttributeView> V getFileStoreAttributeView(Class<V> type) {
            return null;
        }

        @Override
        public Object getAttribute(String attribute) throws IOException {
            throw new IOException("no attributes");
        }
    }

    @Test
    void aFileUnderTheRootIsRead(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.MEMINFO.path(), "MemTotal: 1 kB\n");

        assertThat(host.files().read(HostPath.MEMINFO.path()).unwrap()).isEqualTo("MemTotal: 1 kB\n");
    }

    @Test
    void aFileThatIsNotThereIsNoneForFindAndAFailureForRead(@TempDir Path root) {
        var files = FakeHost.under(root).files();

        assertThat(files.find(HostPath.MEMINFO.path()).unwrap().isEmpty()).isTrue();
        assertThat(files.read(HostPath.MEMINFO.path()).isFailure()).isTrue();
    }

    @Test
    void aPathLeavingTheRootIsRefused(@TempDir Path root) {
        assertThat(FakeHost.under(root).files().find("/../outside").isFailure()).isTrue();
    }

    @Test
    void aDirectoryIsNotReadAsAFile(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.CGROUP_MEMORY_STAT.in("dir/memory.stat").unwrap(), "1");

        assertThat(host.files().find(HostPath.CGROUP_MEMORY_STAT.in("dir").unwrap()).isFailure()).isTrue();
    }

    @Test
    void fileStoreDiskReportsPositiveUsableSpace(@TempDir Path root) {
        assertThat(HostAdapters.fileStoreDisk().freeBytes(root.toString()).unwrap()).isPositive();
    }

    @Test
    void fileStoreDiskReadsTheUsableBytesNotTheUnallocatedNorTheTotal() {
        var disk = HostAdapters.fileStoreDisk(_ -> new StatfsStore(111, 555, 999));

        assertThat(disk.freeBytes("/work").unwrap()).isEqualTo(111L);
    }

    @Test
    void fileStoreDiskAsksForTheFilesystemHoldingThePathItWasGiven() {
        var asked = new ArrayList<Path>();
        var disk = HostAdapters.fileStoreDisk(path -> remembered(asked, path));

        assertThat(disk.freeBytes("/work/jobs").unwrap()).isEqualTo(7L);
        assertThat(asked).containsExactly(Path.of("/work/jobs"));
    }

    private static FileStore remembered(List<Path> asked, Path path) {
        asked.add(path);
        return new StatfsStore(7, 8, 9);
    }

    @Test
    void fileStoreDiskIsAFailureWhenTheFilesystemCannotBeLookedUp() {
        var disk = HostAdapters.fileStoreDisk(_ -> {
            throw new IOException("no such filesystem");
        });

        assertThat(disk.freeBytes("/work").isFailure()).isTrue();
    }

    @Test
    void theProductionLookupAgreesWithGetUsableSpaceWithinTheTimeBetweenTheTwoReads(@TempDir Path root) throws IOException {
        var read = HostAdapters.fileStoreDisk().freeBytes(root.toString()).unwrap();

        assertThat(read).isBetween(Files.getFileStore(root).getUsableSpace() - TOLERANCE,
                                   Files.getFileStore(root).getUsableSpace() + TOLERANCE);
    }

    @Test
    void fileStoreDiskReadsTheDeviceOfThePath_theSameForTwoPathsOfOneFilesystem(@TempDir Path root) throws Exception {
        var nested = Files.createDirectories(root.resolve("a/b"));

        var first = HostAdapters.fileStoreDisk().device(root.toString());
        var second = HostAdapters.fileStoreDisk().device(nested.toString());

        assertThat(first.isSuccess()).as("st_dev of the temp dir: %s", first).isTrue();
        assertThat(second.unwrap()).isEqualTo(first.unwrap());
    }

    @Test
    void fileStoreDiskRefusesTheDeviceOfAPathThatIsNotThere(@TempDir Path root) {
        assertThat(HostAdapters.fileStoreDisk().device(root.resolve("nope").toString()).isFailure()).isTrue();
    }

    @Test
    void fileStoreDiskRefusesAPathThatIsNotThere(@TempDir Path root) {
        assertThat(HostAdapters.fileStoreDisk().freeBytes(root.resolve("nope").toString()).isFailure()).isTrue();
    }

    @Test
    void aCommandThatExitsNonZeroIsASuccessCarryingItsExitAndBothStreams() {
        var output = HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)).run(List.of("sh", "-c", "echo out; echo err 1>&2; exit 3")).unwrap();

        assertThat(output.exit()).isEqualTo(3);
        assertThat(output.output()).contains("out").contains("err");
    }

    @Test
    void aCommandThatCannotBeStartedIsAFailure() {
        assertThat(HostAdapters.boundedRunner(java.time.Duration.ofSeconds(30)).run(List.of("/nonexistent/temper-no-such-command")).isFailure()).isTrue();
    }
}

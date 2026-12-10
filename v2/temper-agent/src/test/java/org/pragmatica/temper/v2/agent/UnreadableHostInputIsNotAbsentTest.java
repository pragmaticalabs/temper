package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.book.Decision;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// C-S2-HOSTREAD M2 for every host file the admission reads: a file that is there and cannot be read (`chmod 000`) fails the
/// decision as `Unreadable` ("Cannot read ..."), never as the file being absent ("No such host file ..."), and never as an
/// accept. Skipped where the denial does not bite (root, an ACL), as in `HostReadThreeWayTest`.
class UnreadableHostInputIsNotAbsentTest {
    private static final String UNREADABLE = "Cannot read ";
    private static final String ABSENT = "No such host file";

    private static Path onDisk(Path root, String hostPath) {
        return root.resolve("." + hostPath);
    }

    private static Result<Decision> decide(FakeHost host, FakeTickets tickets) {
        return BookFixture.admission(host, tickets).decide(BookFixture.offer("t00000000001", GIB), Option.none());
    }

    private static String message(Result<?> result) {
        return result.fold(cause -> cause.message(), value -> "success " + value);
    }

    /// The decision's outcome with the file's permissions removed, restored after; skipped where the denial does not bite.
    private static String deniedMessage(Path file, FakeHost host, FakeTickets tickets) throws IOException {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            assumeTrue(denialBites(file), "chmod 000 does not stop this user from reading " + file);
            return message(decide(host, tickets));
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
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

    @Test
    void aMemInfoThatCannotBeReadIsUnreadableNeverAbsent(@TempDir Path root) throws IOException {
        var host = BookFixture.host(root);
        var shown = deniedMessage(onDisk(root, HostPath.MEMINFO.path()), host, FakeTickets.empty());

        assertThat(shown).contains(UNREADABLE + HostPath.MEMINFO.path()).doesNotContain(ABSENT);
    }

    @Test
    void aQueueMemoryMaxThatCannotBeReadIsUnreadableNeverAbsent(@TempDir Path root) throws IOException {
        var path = HostPath.CGROUP_MEMORY_MAX.in(Cgroups.QUEUE).unwrap();
        var host = BookFixture.host(root);
        var shown = deniedMessage(onDisk(root, path), host, FakeTickets.empty());

        assertThat(shown).contains(UNREADABLE + path).doesNotContain(ABSENT);
    }

    @Test
    void aRunningJobsMemoryCurrentThatCannotBeReadIsUnreadableNeverAbsent(@TempDir Path root) throws IOException {
        var path = HostPath.CGROUP_MEMORY_CURRENT.in(BookFixture.AGENT_CG.jobCgroup(TicketId.fromWire("g00000000001"))).unwrap();
        var host = BookFixture.host(root, BookFixture.DEFAULT_QUEUE_MAX, BookFixture.DEFAULT_MEM_TOTAL, Map.of("g00000000001", GIB));
        var shown = deniedMessage(onDisk(root, path), host, FakeTickets.empty().granted("g00000000001", GIB));

        assertThat(shown).contains(UNREADABLE + path).doesNotContain(ABSENT);
    }

    @Test
    void aMemInfoThatIsNotThereIsAbsentAndStillFailsTheDecision(@TempDir Path root) {
        var host = FakeHost.under(root).memoryMax(Cgroups.QUEUE, 10 * GIB);

        assertThat(message(decide(host, FakeTickets.empty()))).contains(ABSENT + ": " + HostPath.MEMINFO.path()).doesNotContain(UNREADABLE);
    }
}

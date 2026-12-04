package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.Admission;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// C-S2-HOSTREAD (the read ends as read, proven absent or unreadable): an input the agent cannot read is a failure of the
/// decision, never a quiet accept and never an empty book. A caller that gets the failure accepts nothing.
class UnreadableInputAcceptsNothingTest {
    private static boolean fails(FakeHost host, FakeTickets tickets) {
        return BookFixture.admission(host, tickets).decide(BookFixture.offer("t1", GIB), Option.none()).isFailure();
    }

    @Test
    void aControlWithEveryInputReadableAccepts(@TempDir Path root) {
        assertThat(fails(BookFixture.host(root), FakeTickets.empty().accepted("a1", 1, GIB).granted("g1", GIB).sealed("g1"))).isFalse();
    }

    @Test
    void aTicketListingThatCannotBeReadFailsTheDecision(@TempDir Path root) {
        assertThat(fails(BookFixture.host(root), FakeTickets.empty().unreadableListing())).isTrue();
    }

    @Test
    void aSealMarkerThatCannotBeReadFailsTheDecision(@TempDir Path root) {
        assertThat(fails(BookFixture.host(root), FakeTickets.empty().accepted("a1", 1, GIB).unreadable("a1", BookPaths.SEALED))).isTrue();
    }

    @Test
    void anAcceptFileThatCannotBeReadFailsTheDecision(@TempDir Path root) {
        assertThat(fails(BookFixture.host(root), FakeTickets.empty().unreadable("a1", BookPaths.ACCEPT))).isTrue();
    }

    @Test
    void aGrantFileThatCannotBeReadFailsTheDecision(@TempDir Path root) {
        assertThat(fails(BookFixture.host(root), FakeTickets.empty().unreadable("g1", BookPaths.GRANT))).isTrue();
    }

    @Test
    void aMissingMemTotalFailsTheDecision(@TempDir Path root) {
        var host = FakeHost.under(root).memoryMax("temper.slice", 10 * GIB);

        assertThat(fails(host, FakeTickets.empty())).isTrue();
    }

    @Test
    void aMissingQueueCapFailsTheDecision(@TempDir Path root) {
        var host = FakeHost.under(root).file(HostPath.MEMINFO.path(), BookFixture.memInfo(16 * GIB));

        assertThat(fails(host, FakeTickets.empty())).isTrue();
    }

    @Test
    void aRunningJobWhoseCgroupCannotBeReadFailsTheDecision(@TempDir Path root) {
        var host = BookFixture.host(root).unreadable(HostPath.CGROUP_MEMORY_CURRENT.in(BookPaths.jobCgroup(FakeTickets.id("g1"))).unwrap());

        assertThat(fails(host, FakeTickets.empty().granted("g1", GIB))).isTrue();
    }

    @Test
    void aRunningJobWhoseMemoryStatCannotBeReadFailsTheDecision(@TempDir Path root) {
        var cgroup = BookPaths.jobCgroup(FakeTickets.id("g1"));
        var host = BookFixture.host(root).file(HostPath.CGROUP_MEMORY_CURRENT.in(cgroup).unwrap(), "1\n").unreadable(HostPath.CGROUP_MEMORY_STAT.in(cgroup).unwrap());

        assertThat(fails(host, FakeTickets.empty().granted("g1", GIB))).isTrue();
    }

    @Test
    void aRunningJobWithOneCgroupFileAbsentAndTheOtherUnreadableFailsTheDecision(@TempDir Path root) {
        var host = BookFixture.host(root).unreadable(HostPath.CGROUP_MEMORY_STAT.in(BookPaths.jobCgroup(FakeTickets.id("g1"))).unwrap());

        assertThat(fails(host, FakeTickets.empty().granted("g1", GIB))).isTrue();
    }

    @Test
    void aNegativeAgentTermIsRefusedAtConstruction(@TempDir Path root) {
        var host = BookFixture.host(root, 10 * GIB, 16 * GIB, Map.of());

        assertThat(Admission.admission(host.files(), BookStores.jsonStore(FakeTickets.empty()), BookFixture.AGENT, -1).isFailure()).isTrue();
    }
}

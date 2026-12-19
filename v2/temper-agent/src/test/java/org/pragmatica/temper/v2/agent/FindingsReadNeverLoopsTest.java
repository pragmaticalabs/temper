package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.GuardedFindingsSource;
import org.pragmatica.temper.v2.agent.report.ReportUnreadable;
import org.pragmatica.temper.v2.agent.seam.HostError.Malformed;
import org.pragmatica.temper.v2.agent.unit.FindingsSource;
import org.pragmatica.temper.v2.agent.unit.RecordFindings;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// C-T492 invariants 2 and 3 (#492): a seal whose findings read failed is not retried in a loop on restart. The incident (cloudbb-14, 2026-12-19): the read of a 317 MB report ran the agent out of
/// heap, systemd restarted it, the restarted agent sealed the same ticket and read the same report: `restart-storm`, host dead. The findings source of the seal is guarded per ticket: an `Error` of the
/// read is that ticket's unreadable findings (the seal goes on, the agent serves the next ticket), and every read is counted on the disk before it is made, so a read that killed the JVM is seen by
/// the restart, and a ticket whose read was begun twice and never finished is sealed without a third.
class FindingsReadNeverLoopsTest {
    private static final TicketId POISON = SealFixture.TICKET;
    private static final String SHOW = UnitShowFixture.ended("success", "exited", 0);
    private static final String CUT = "/ws/t00000000001/m-dht/target/surefire-reports/TEST-p.CutTest.xml";

    /// The kinds of read the inner source makes.
    private enum Read {
        HEAP_GONE,
        CUT_REPORT,
        COUNTED,
        /// Counted, and the ticket's directory made read-only within the read, so the count cannot be cleared after it.
        COUNTED_UNCLEARABLE
    }

    /// The inner source: reads the way the test says, every call counted.
    private static final class Inner implements FindingsSource {
        private final Read read;
        private final Path tickets;
        final List<TicketId> calls = new ArrayList<>();

        Inner(Read read, Path tickets) {
            this.read = read;
            this.tickets = tickets;
        }

        @Override
        public Result<RecordFindings> findings(TicketId id, Option<Spec> spec) {
            calls.add(id);
            return switch (read) {
                case HEAP_GONE -> throw new OutOfMemoryError("Java heap space (test)");
                case CUT_REPORT -> ReportUnreadable.reportUnreadable(CUT, Malformed.malformed("report " + CUT, "XML document structures must start and end within the same entity."))
                                                   .result();
                case COUNTED -> Result.success(SealFixture.FINDINGS);
                case COUNTED_UNCLEARABLE -> Result.success(permitted(tickets.resolve(id.value()), "r-xr-xr-x")).map(_ -> SealFixture.FINDINGS);
            };
        }
    }

    /// The seal as the agent's sweep calls it: an `Error` that leaves it is the agent's main thread dying (the restart storm of #492), so it is a named failure here (JUnit itself would rethrow an
    /// `OutOfMemoryError` out of the test and take the fork down without naming the test).
    private static Result<PollBody.Sealed> sealed(Inner inner, Path tickets, SealFixture fixture) {
        try {
            return fixture.findings(GuardedFindingsSource.guarded(inner, tickets))
                          .sealer()
                          .seal(fixture.job(false));
        } catch (Throwable escaped) {
            throw new AssertionError("an Error of the findings read left the seal and would end the agent: " + escaped, escaped);
        }
    }

    private static Path permitted(Path directory, String permissions) {
        try {
            return Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString(permissions));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String recordText(SealFixture fixture) {
        return new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);
    }

    private static Path attempts(Path tickets) {
        return tickets.resolve(POISON.value()).resolve(GuardedFindingsSource.ATTEMPTS);
    }

    /// Reads begun by an agent that died within them: the count on the disk and nothing else.
    private static void begun(Path tickets, int reads) throws IOException {
        Files.createDirectories(tickets.resolve(POISON.value()));
        Files.write(attempts(tickets), new byte[reads]);
    }

    @Test
    void anErrorOfTheFindingsRead_sealsTheTicketUnreadableOnce_andTheAgentGoesOn(@TempDir Path root) {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var inner = new Inner(Read.HEAP_GONE, tickets);

        var sealed = sealed(inner, tickets, fixture);

        assertThat(sealed.isSuccess()).as("the Error is the ticket's unreadable findings, the seal goes on: %s", sealed).isTrue();
        assertThat(recordText(fixture)).as("the record names the read's failure").contains("unreadable: ").contains("OutOfMemoryError");
        assertThat(inner.calls).as("one read").hasSize(1);
        assertThat(Files.exists(attempts(tickets))).as("a read that ended leaves no count").isFalse();
    }

    @Test
    void aCutReport_sealsWithTheNamedCauseNamingTheFile_inOneRead(@TempDir Path root) {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var inner = new Inner(Read.CUT_REPORT, tickets);

        var sealed = sealed(inner, tickets, fixture);

        assertThat(sealed.isSuccess()).as("a cut report is the ticket's unreadable findings: %s", sealed).isTrue();
        assertThat(recordText(fixture)).as("the unreadable row names the file").contains("unreadable: ").contains(CUT);
        assertThat(inner.calls).as("one read").hasSize(1);
    }

    /// The restart IS the loop: an agent that died within its read left one read begun; the restarted agent reads once more, and a read that ends seals the ticket as before.
    @Test
    void aReadBegunOnceByAnAgentThatDied_isMadeOnceMore_andClearedWhenItEnds(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var inner = new Inner(Read.COUNTED, tickets);

        begun(tickets, 1);
        var sealed = sealed(inner, tickets, fixture);

        assertThat(sealed.isSuccess()).as("sealed: %s", sealed).isTrue();
        assertThat(recordText(fixture)).as("with the counts the read gave").doesNotContain("unreadable");
        assertThat(inner.calls).as("one read after the restart").hasSize(1);
        assertThat(Files.exists(attempts(tickets))).as("the count is cleared").isFalse();
    }

    /// Two reads begun and never finished are two agents killed by this ticket's reports: the restart seals it without a third read, with the named reason, and goes on polling.
    @Test
    void twoReadsBegunByAgentsThatDied_areNotFollowedByAThird_andTheTicketSealsUnreadable(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var inner = new Inner(Read.HEAP_GONE, tickets);

        begun(tickets, 2);
        var sealed = sealed(inner, tickets, fixture);

        assertThat(sealed.isSuccess()).as("sealed without a read: %s", sealed).isTrue();
        assertThat(inner.calls).as("no read was made").isEmpty();
        assertThat(recordText(fixture)).as("the named reason").contains("unreadable: ").contains("findings read of ticket t00000000001 was begun 2 times");
    }

    /// FER pinned: a count that cannot be cleared after a read that ended is dropped; the findings the read gave are the record's, never `unreadable` for want of a clear.
    @Test
    void aCountThatCannotBeClearedAfterARead_dropsTheClear_andKeepsTheFindings(@TempDir Path root) {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var inner = new Inner(Read.COUNTED_UNCLEARABLE, tickets);

        try {
            var sealed = sealed(inner, tickets, fixture);

            assertThat(sealed.isSuccess()).as("sealed: %s", sealed).isTrue();
            assertThat(recordText(fixture)).as("with the counts the read gave").doesNotContain("unreadable");
            assertThat(Files.exists(attempts(tickets))).as("the clear failed: the count is still there").isTrue();
        } finally {
            permitted(tickets.resolve(POISON.value()), "rwxr-xr-x");
        }
    }
}

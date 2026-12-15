package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.ArchiveTars;
import org.pragmatica.temper.v2.agent.adapter.GuardedArchiveStore;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.agent.unit.ArchiveStore;
import org.pragmatica.temper.v2.agent.unit.Sealer;
import org.pragmatica.temper.v2.agent.unit.UnitError;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// C-378 (b), #378 mechanism 2: a ticket whose archive fails TWICE is sealed `LOST(archive-failed)` and never tried again; an `Error` of the archive is that ticket's failure and not the agent's; the count of
/// attempts is on the disk, so the restart that an attempt's death causes does not reset it. The archive of the ticket `POISON` fails on every attempt (as the test says: an `Error`, an exception, or a failed `Result`),
/// the archive of `OTHER` is made.
class ArchiveFailingTwiceSealsLostTest {
    private static final TicketId POISON = SealFixture.TICKET;
    private static final TicketId OTHER = TicketId.fromWire("t00000000009");
    private static final String SHOW = UnitShowFixture.ended("success", "exited", 0);

    /// The kinds of failure an attempt can end in.
    private enum Failure {
        ERROR,
        EXCEPTION,
        RESULT
    }

    /// The inner store: the poison ticket's archive fails the way the test says, any other's is made, and every `assemble` is counted.
    private static final class Inner implements ArchiveStore {
        private final ArchiveStore disk;
        private final Failure failure;
        final List<TicketId> calls = new ArrayList<>();
        /// How many of the next `keep` calls fail (the seal's own failure after an archive that was made).
        int keepsToFail;
        /// When set, the poison ticket's archive is made (the disk's) instead of failing.
        boolean archiveWorks;

        Inner(ArchiveStore disk, Failure failure) {
            this.disk = disk;
            this.failure = failure;
        }

        @Override
        public Result<Archive> assemble(TicketId id) {
            calls.add(id);
            if (archiveWorks || !id.equals(POISON)) {
                return disk.abandoned(id);
            }
            return switch (failure) {
                case ERROR -> throw new OutOfMemoryError("Java heap space (test)");
                case EXCEPTION -> throw new IllegalStateException("boom (test)");
                case RESULT -> Causes.cause("the archive cannot be built (test)").result();
            };
        }

        @Override
        public Result<Archive> abandoned(TicketId id) {
            return disk.abandoned(id);
        }

        @Override
        public Result<Unit> keep(TicketId id, Archive archive) {
            return keepsToFail-- > 0 ? Causes.cause("keep failed (test)").result() : disk.keep(id, archive);
        }

        long callsFor(TicketId id) {
            return calls.stream().filter(id::equals).count();
        }
    }

    private static Fn1<ArchiveStore, ArchiveStore> guarding(Inner[] seen, Failure failure, Path tickets) {
        return disk -> {
            seen[0] = new Inner(disk, failure);
            return GuardedArchiveStore.guarded(seen[0], tickets);
        };
    }

    /// The seal as the agent's sweep calls it: whatever the archive throws, the call returns. An `Error` that leaves it is the agent's main thread dying (the 598 restarts of #378), so it is a named failure here
    /// (JUnit itself would rethrow an `OutOfMemoryError` out of the test and take the fork down without naming the test).
    private static Result<PollBody.Sealed> sealed(Sealer sealer, SealFixture fixture) {
        try {
            return sealer.seal(fixture.job(false));
        } catch (Throwable escaped) {
            throw new AssertionError("an Error of the archive left the seal and would end the agent: " + escaped, escaped);
        }
    }

    private static String recordText(SealFixture fixture) {
        return new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);
    }

    private static long counted(Path tickets, TicketId id) throws IOException {
        return Files.size(tickets.resolve(id.value()).resolve(GuardedArchiveStore.ATTEMPTS));
    }

    private void firstAttemptCountsAndSecondSeals(Failure failure, Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var inner = new Inner[1];
        var fixture = SealFixture.of(root, SHOW);
        var sealer = fixture.sealerArchiving(guarding(inner, failure, tickets));

        var first = sealed(sealer, fixture);

        assertThat(first.isFailure()).as("the first attempt that fails is the seal's failure (the next poll tries again), %s", failure).isTrue();
        assertThat(fixture.written).as("no record yet").isEmpty();
        assertThat(counted(tickets, POISON)).as("the attempt is counted").isEqualTo(1);

        var second = sealed(sealer, fixture);

        assertThat(second.isSuccess()).as("the second failure seals the ticket, %s: %s", failure, second).isTrue();
        assertThat(recordText(fixture)).as("with the named reason").contains("archive-failed");
        assertThat(inner[0].callsFor(POISON)).as("two attempts were made, no more").isEqualTo(2);

        var after = GuardedArchiveStore.guarded(inner[0], tickets).assemble(POISON);

        assertThat(after.isFailure()).as("an abandoned ticket's archive is never attempted again").isTrue();
        org.pragmatica.lang.Cause refusal = after.fold(cause -> cause, archive -> Causes.cause("made"));

        assertThat((Object) refusal).isInstanceOf(UnitError.ArchiveAbandoned.class);
        assertThat(inner[0].callsFor(POISON)).as("still two attempts").isEqualTo(2);
        assertThat(GuardedArchiveStore.guarded(inner[0], tickets).assemble(OTHER).isSuccess()).as("the next ticket handed to the agent is served").isTrue();
    }

    @Test
    void anErrorOfTheArchive_isCounted_thenSealsTheTicketLost_andTheAgentServesTheNextTicket(@TempDir Path root) throws IOException {
        firstAttemptCountsAndSecondSeals(Failure.ERROR, root);
    }

    @Test
    void anExceptionOfTheArchive_isCounted_thenSealsTheTicketLost(@TempDir Path root) throws IOException {
        firstAttemptCountsAndSecondSeals(Failure.EXCEPTION, root);
    }

    @Test
    void aFailedResultOfTheArchive_isCounted_thenSealsTheTicketLost(@TempDir Path root) throws IOException {
        firstAttemptCountsAndSecondSeals(Failure.RESULT, root);
    }

    /// The restart IS the loop: a new agent over the same disk has a store with no memory, and the second attempt after the restart seals.
    @Test
    void theCountSurvivesARestart_soTheSecondAttemptAfterItSeals(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var before = new Inner[1];
        var first = sealed(fixture.sealerArchiving(guarding(before, Failure.ERROR, tickets)), fixture);
        var after = new Inner[1];
        var restarted = fixture.sealerArchiving(guarding(after, Failure.ERROR, tickets));
        var second = sealed(restarted, fixture);

        assertThat(first.isFailure()).isTrue();
        assertThat(second.isSuccess()).as("the restarted agent's first attempt is the ticket's second: %s", second).isTrue();
        assertThat(recordText(fixture)).contains("archive-failed");
        assertThat(after[0].callsFor(POISON)).as("one attempt after the restart").isEqualTo(1);
    }

    /// An attempt that killed the JVM leaves the count begun and nothing else: the restart finds two begun and makes no third.
    @Test
    void twoAttemptsBegunByAnAgentThatDied_areNotFollowedByAThird(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var inner = new Inner[1];

        Files.createDirectories(tickets.resolve(POISON.value()));
        Files.write(tickets.resolve(POISON.value()).resolve(GuardedArchiveStore.ATTEMPTS), new byte[]{1, 1});

        var sealed = sealed(fixture.sealerArchiving(guarding(inner, Failure.ERROR, tickets)), fixture);

        assertThat(sealed.isSuccess()).as("sealed without an attempt: %s", sealed).isTrue();
        assertThat(inner[0].callsFor(POISON)).as("no attempt was made").isZero();
        assertThat(recordText(fixture)).contains("archive-failed");
    }

    @Test
    void anArchiveThatSucceeds_isCountedAndSealsAsBefore(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var fixture = SealFixture.of(root, SHOW);
        var sealed = sealed(fixture.sealerArchiving(disk -> GuardedArchiveStore.guarded(disk, tickets)), fixture);

        assertThat(sealed.isSuccess()).as("%s", sealed).isTrue();
        assertThat(recordText(fixture)).doesNotContain("archive-failed");
        assertThat(tickets.resolve(POISON.value()).resolve(GuardedArchiveStore.ATTEMPTS)).as("a successful archive clears its count").doesNotExist();
    }

    /// F1 of the review of #382: archive OK, the seal fails twice after it, then the archive is made again: the count is of consecutive FAILED attempts, so the third retry is not `LOST(archive-failed)`.
    @Test
    void anArchiveThatSucceeded_isNotCountedAgainstTheRetriesOfASealThatFailedAfterIt(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var inner = new Inner[1];
        var fixture = SealFixture.of(root, SHOW);
        var sealer = fixture.sealerArchiving(guarding(inner, Failure.RESULT, tickets));

        inner[0].archiveWorks = true;
        inner[0].keepsToFail = 2;

        assertThat(sealed(sealer, fixture).isFailure()).as("the first seal fails at keep").isTrue();
        assertThat(sealed(sealer, fixture).isFailure()).as("the second seal fails at keep").isTrue();

        var third = sealed(sealer, fixture);

        assertThat(third.isSuccess()).as("the third retry seals: %s", third).isTrue();
        assertThat(recordText(fixture)).as("a real result, not a lost one").doesNotContain("archive-failed");
        assertThat(inner[0].callsFor(POISON)).as("the archive was made on every retry").isEqualTo(3);
    }

    /// The cleared count does not forgive a later true double failure: the same ticket, once its archive fails twice in a row, is sealed `LOST(archive-failed)`.
    @Test
    void aClearedCount_stillLetsALaterTrueDoubleFailureSealLost(@TempDir Path root) throws IOException {
        var tickets = root.resolve("tickets");
        var inner = new Inner[1];
        var fixture = SealFixture.of(root, SHOW);
        var sealer = fixture.sealerArchiving(guarding(inner, Failure.RESULT, tickets));

        inner[0].archiveWorks = true;
        inner[0].keepsToFail = 1;

        assertThat(sealed(sealer, fixture).isFailure()).as("archive made, keep failed").isTrue();
        assertThat(tickets.resolve(POISON.value()).resolve(GuardedArchiveStore.ATTEMPTS)).as("cleared before the seal went on").doesNotExist();

        inner[0].archiveWorks = false;

        assertThat(sealed(sealer, fixture).isFailure()).as("first failure of the archive").isTrue();

        var last = sealed(sealer, fixture);

        assertThat(last.isSuccess()).as("second consecutive failure seals: %s", last).isTrue();
        assertThat(recordText(fixture)).contains("archive-failed");
    }

    @Test
    void theAbandonedArchiveHoldsNoPartsAndNoCut() {
        var archive = ArchiveTars.archive(new byte[0], 0, new byte[0]).unwrap();

        assertThat(archive.ref().cuts().map(List::size).or(0)).isZero();
    }
}

package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SSTART-B2-SOURCE (TK3): the workspace of a job is prepared at its START, in the agent before the unit, and never on the poll thread (T = 60 s, and a fetch
/// of a bundle outlasts it): the start begins the prepare and returns, a LATER poll reads the outcome. The path is the production one: the controller is a
/// loopback server serving the bundle to the production `HttpSourceFetch`, git is a script, the unit's `systemd-run` is recorded.
/// (a) a prepare slower than a poll never holds the poll, and until it ends the ticket is neither started nor sealed; (b) a good prepare starts the unit in the prepared
/// workspace, a deterministic failure seals the ticket terminal (`REFUSED`, findings `no run`, no unit) and a transient one seals it `LOST(start-failed)`;
/// (c) a prepare that outlasts its deadline seals `LOST(start-failed)` and a prepare that ends after that starts nothing.
class SourceIsPreparedAtStartTest {
    private static final int SECONDS = 10;

    @Test
    void aPrepareSlowerThanAPoll_neverHoldsThePoll_andTheTicketIsNeitherStartedNorSealedUntilItEnds(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).holding()) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(path.entered.await(SECONDS, TimeUnit.SECONDS)).as("the prepare began (git was asked), off the poll").isTrue();
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(path.started).as("no unit while the prepare runs").isEmpty();
            assertThat(wiring.has(StartPathFixture.ID, BookPaths.UNIT)).as("unit.json while the prepare runs").isFalse();
            assertThat(wiring.has(StartPathFixture.ID, BookPaths.SEALED)).as("record.json while the prepare runs").isFalse();
            path.release();
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.UNIT), SECONDS)).as("the unit starts once the prepare has ended").isTrue();
            assertThat(path.started).as("systemd-run").hasSize(1);
            assertThat(path.started.getFirst()).as("the unit starts in the prepared workspace").contains("WorkingDirectory=/state/ws/" + StartPathFixture.ID.value());
            assertThat(path.git).as("the workspace is added where the unit starts").anyMatch(call -> call.startsWith("worktree add --detach") && call.contains("/state/ws/" + StartPathFixture.ID.value()));
            assertThat(wiring.has(StartPathFixture.ID, BookPaths.SEALED)).as("record.json").isFalse();
            assertThat(wiring.alarms).as("alarms").isEmpty();
        }
    }

    @Test
    void aDeterministicFailure_isSealedTerminalByALaterPoll_withNoUnitAndNoRun(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).serving("not the bundle".getBytes())) {
            var wiring = path.wiring(state);
            var sent = new ArrayList<PollBody>();
            var loop = path.loop(wiring, quiet, sent);

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(wiring.has(StartPathFixture.ID, BookPaths.SEALED)).as("the poll that begins the prepare seals nothing").isFalse();
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("a later poll seals the ticket, durably").isTrue();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).as("a deterministic failure is terminal, not a LOST that is run again").isEqualTo("REFUSED(agent-failed)");
            assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).as("findings: no run, and the SourceError that made it so is in the record").startsWith("no run: ").contains("hashes to");
            assertThat(path.started).as("no unit").isEmpty();
            loop.pollOnce().unwrap();
            assertThat(sent.getLast().sealed().stream().map(sealed -> sealed.id())).as("sealed[] of the next poll").contains(StartPathFixture.ID);
            assertThat(wiring.alarms.stream().map(alarm -> alarm.line())).as("the SourceError is the cause the operator reads").anyMatch(line -> line.contains(StartPathFixture.ID.value()) && line.contains("hashes to"));
            assertThat(path.git).as("a bundle that is not the named one never reaches git").noneMatch(call -> call.startsWith("bundle") || call.startsWith("worktree add"));
        }
    }

    @Test
    void aTransientFailure_isSealedLostStartFailed_byALaterPoll_withNoUnit(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).missing()) {
            var wiring = path.wiring(state);
            var sent = new ArrayList<PollBody>();
            var loop = path.loop(wiring, quiet, sent);

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("a later poll seals the ticket, durably").isTrue();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).as("a transient failure is LOST, which can be run again").isEqualTo("LOST(start-failed)");
            assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).as("findings: no run, and the SourceError that made it so is in the record").startsWith("no run: ").contains("could not be fetched");
            assertThat(path.started).as("no unit").isEmpty();
            loop.pollOnce().unwrap();
            assertThat(sent.getLast().sealed().stream().map(sealed -> sealed.id())).as("sealed[] of the next poll").contains(StartPathFixture.ID);
        }
    }

    @Test
    void aPrepareThatOutlastsItsDeadline_isSealedLost_andOneThatEndsAfterwardsStartsNothing(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).holding()) {
            var wiring = path.wiring(state, Duration.ofMillis(300));
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
            StartPathFixture.pollsOnTime(loop, SECONDS);
            assertThat(path.entered.await(SECONDS, TimeUnit.SECONDS)).as("the prepare began").isTrue();
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE), SECONDS)).as("the deadline passed: the ticket is sealed").isTrue();
            assertThat(StartPathFixture.verdictOf(StartPathFixture.recordOf(wiring))).as("an expired prepare is LOST").isEqualTo("LOST(start-failed)");
            path.release();
            Thread.sleep(500);
            var calls = path.git.size();

            for (var poll = 0; poll < 5; poll++) {
                StartPathFixture.pollsOnTime(loop, SECONDS);
            }
            Thread.sleep(200);
            assertThat(path.started).as("a prepare that ended after the seal starts no unit").isEmpty();
            assertThat(wiring.has(StartPathFixture.ID, BookPaths.UNIT)).as("unit.json").isFalse();
            assertThat(path.git.size()).as("a sealed ticket that running[] still states is not prepared again").isEqualTo(calls);
        }
    }
}

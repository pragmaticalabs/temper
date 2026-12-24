package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#568: what a killed agent leaves half done is picked up by the next one. The kill between `systemd-run` and the write of
/// `unit.json` is a unit that runs and a ticket with no identity.
class RestartPicksUpAStartedUnitTest {
    private static final String OTHER_GROUP = "/somewhere.else/temper-job-t00000000001.service";
    /// The stack of the agent's threads (`-Xss512k` in `temper-agent.service`).
    private static final long AGENT_STACK = 512 * 1024;
    private static final UnaryOperator<AgentSeams> REAL_STOP = seams -> AgentSeams.agentSeams(seams.runner(),
                                                                                              seams.git(),
                                                                                              real -> real,
                                                                                              seams.alarms(),
                                                                                              seams.findings(),
                                                                                              seams.prepareDeadline(),
                                                                                              seams.preparations(),
                                                                                              seams.clock());

    @TempDir
    Path root;
    @TempDir
    Path state;
    @TempDir
    Path quiet;

    private final List<PollBody> sent = new ArrayList<>();
    private StartPathFixture host;

    @BeforeEach
    void open() throws IOException {
        host = new StartPathFixture(root);
    }

    @AfterEach
    void close() {
        host.close();
    }

    private ProductionWiringFixture agent() throws IOException {
        return host.wiring(state, REAL_STOP);
    }

    private PollLoop loop(ProductionWiringFixture agent) {
        return host.loop(agent, quiet, sent);
    }

    /// The agent starts the ticket's unit and is killed before `unit.json` is written.
    private void killedAfterTheStart() throws Exception {
        var first = agent();

        first.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
        assertThat(StartPathFixture.pollsUntil(loop(first), () -> first.has(StartPathFixture.ID, BookPaths.UNIT), 20)).isTrue();
        Files.delete(first.ticket(StartPathFixture.ID).resolve(BookPaths.UNIT));
    }

    private void polls(PollLoop loop, int times) throws InterruptedException {
        for (var poll = 0; poll < times; poll++) {
            loop.pollOnce().unwrap();
            Thread.sleep(50);
        }
    }

    private String identity(ProductionWiringFixture agent) throws IOException {
        return Files.readString(agent.ticket(StartPathFixture.ID).resolve(BookPaths.UNIT));
    }

    @Test
    void aRunningUnit_isAdoptedBeforeTheFirstPoll_andNothingIsPreparedAgain() throws Exception {
        killedAfterTheStart();
        var git = host.git.size();
        var next = agent();

        assertThat(next.has(StartPathFixture.ID, BookPaths.UNIT)).as("adopted before any poll").isTrue();
        assertThat(identity(next)).contains(StopFixture.INVOCATION);
        polls(loop(next), 10);
        assertThat(host.git).hasSize(git);
        assertThat(host.started).hasSize(1);
    }

    @Test
    void aUnitWithVeryLongArguments_isAdopted_onTheAgentsOwnStack() throws Exception {
        killedAfterTheStart();
        host.showing(UnitShowFixture.adoptable(StopFixture.INVOCATION, StopFixture.CGROUP)
                                    .replace("-B verify", "-B verify -Dit.test=\\\"" + "SomeLongIT,".repeat(10_000) + "\\\""));
        var next = new ArrayList<ProductionWiringFixture>();
        var broke = new ArrayList<Throwable>();
        var start = new Thread(null,
                               () -> {
                                   try {
                                       next.add(agent());
                                   } catch (Throwable thrown) {
                                       broke.add(thrown);
                                   }
                               },
                               "agent-start",
                               AGENT_STACK);

        start.start();
        start.join();
        assertThat(broke).isEmpty();
        assertThat(identity(next.getFirst())).contains(StopFixture.INVOCATION);
    }

    @Test
    void aPickUpThatBreaks_isTheAlarmOfItsTicket_andTheOthersArePickedUp() throws Exception {
        var broken = TicketId.fromWire("a00000000001");

        killedAfterTheStart();
        agent().grantedFrom(broken, StartPathFixture.SOURCE);
        Files.deleteIfExists(agentTicket(BookPaths.UNIT));
        host.crashingShowsOf(broken);
        var next = agent();

        assertThat(next.has(StartPathFixture.ID, BookPaths.UNIT)).as("the other ticket is picked up at the start").isTrue();
        polls(loop(next), 3);
        assertAlarmed("adopt-failed " + broken.value());
        assertThat(next.has(broken, BookPaths.UNIT)).isFalse();
        assertThat(host.started).as("nothing is started while the answer is unknown").hasSize(1);
    }

    private Path agentTicket(String name) {
        return host.root().resolve("state/tickets").resolve(StartPathFixture.ID.value()).resolve(name);
    }

    @Test
    void aCancelledTicket_hasItsAdoptedUnitStopped() throws Exception {
        killedAfterTheStart();
        var next = agent();

        next.loopReplying(ProductionWiringFixture.cancelling(StartPathFixture.ID)).pollOnce().unwrap();
        assertThat(host.stops).anyMatch(command -> command.contains(" stop "));
    }

    @Test
    void aRevokedTicket_hasItsAdoptedUnitStopped() throws Exception {
        killedAfterTheStart();
        var next = agent();

        next.loopReplying(ProductionWiringFixture.revoking(StartPathFixture.ID)).pollOnce().unwrap();
        assertThat(host.stops).anyMatch(command -> command.contains(" stop "));
        assertThat(next.has(StartPathFixture.ID, BookPaths.GRANT)).isFalse();
    }

    @Test
    void aUnitThatEndedWithZero_whileTheAgentWasAway_isSealedWithThatExit() throws Exception {
        assertSealedWithItsExit(0);
    }

    @Test
    void aUnitThatEndedWithThree_whileTheAgentWasAway_isSealedWithThatExit() throws Exception {
        assertSealedWithItsExit(3);
    }

    private void assertSealedWithItsExit(int status) throws Exception {
        killedAfterTheStart();
        host.showing(UnitShowFixture.endedAdoptable(status));
        var next = agent();

        assertThat(next.has(StartPathFixture.ID, BookPaths.UNIT)).as("a finished unit is adopted with no control group").isTrue();
        assertThat(StartPathFixture.pollsUntil(loop(next), () -> next.has(StartPathFixture.ID, BookPaths.DURABLE), 20)).isTrue();
        assertThat(StartPathFixture.recordOf(next).exit()).isEqualTo(Exit.Exited.exited(status));
    }

    @Test
    void anAdoptedUnitThatVanishes_isSealedLost_andNotStartedAgain() throws Exception {
        killedAfterTheStart();
        var next = agent();

        host.showing("LoadState=not-found\n");
        assertThat(StartPathFixture.pollsUntil(loop(next), () -> next.has(StartPathFixture.ID, BookPaths.DURABLE), 20)).isTrue();
        assertThat(StartPathFixture.recordOf(next).exit()).isInstanceOf(Exit.Lost.class);
        assertThat(host.started).hasSize(1);
    }

    @Test
    void aReadThatFailsAtTheStart_preparesNothing_andTheUnitIsAdoptedWhenItWorks() throws Exception {
        killedAfterTheStart();
        var git = host.git.size();

        host.failingShows(3);
        var next = agent();
        var loop = loop(next);

        assertThat(next.has(StartPathFixture.ID, BookPaths.UNIT)).isFalse();
        loop.pollOnce().unwrap();
        assertThat(host.git).as("nothing is prepared while the answer is unknown").hasSize(git);
        assertAlarmed("adopt-failed " + StartPathFixture.ID.value());
        assertThat(StartPathFixture.pollsUntil(loop, () -> next.has(StartPathFixture.ID, BookPaths.UNIT), 20)).isTrue();
        assertThat(host.git).hasSize(git);
        assertThat(host.started).hasSize(1);
    }

    @Test
    void aReadThatFailsAfterSystemdRun_isFollowedByAdoption_notByASecondStart() throws Exception {
        var first = agent();
        var loop = loop(first);

        first.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
        host.failingShows(1);
        assertThat(StartPathFixture.pollsUntil(loop, () -> !host.started.isEmpty(), 20)).isTrue();
        assertThat(first.has(StartPathFixture.ID, BookPaths.UNIT)).isFalse();
        assertThat(StartPathFixture.pollsUntil(loop, () -> first.has(StartPathFixture.ID, BookPaths.UNIT), 20)).isTrue();
        assertThat(host.started).hasSize(1);
    }

    @Test
    void aUnitOfAnotherTicket_isNeverAdopted() throws Exception {
        assertNeverAdopted(UnitShowFixture.adoptable(StopFixture.INVOCATION,
                                                     StopFixture.CGROUP,
                                                     "t00000000002",
                                                     UnitShowFixture.STARTED_LATER));
    }

    @Test
    void theTicketNamedInsideAnotherVariablesValue_isNeverAdopted() throws Exception {
        assertNeverAdopted(UnitShowFixture.adoptable(StopFixture.INVOCATION,
                                                     StopFixture.CGROUP,
                                                     "t00000000002",
                                                     UnitShowFixture.STARTED_LATER)
                                          .replace("-B verify\"", "-B TEMPER_TICKET=" + StartPathFixture.ID.text() + " verify\""));
    }

    @Test
    void aUnitStartedBeforeTheGrant_isNeverAdopted() throws Exception {
        assertNeverAdopted(UnitShowFixture.adoptable(StopFixture.INVOCATION,
                                                     StopFixture.CGROUP,
                                                     StopFixture.TICKET.value(),
                                                     "Wed 2020-01-01 00:00:00 UTC"));
    }

    @Test
    void aRunningUnitInAnotherCgroup_isNotAdopted() throws Exception {
        assertNeverAdopted(UnitShowFixture.adoptable(StopFixture.INVOCATION, OTHER_GROUP));
    }

    private void assertAlarmed(String text) {
        assertThat(sent).flatExtracting(PollBody::localAlarms).anyMatch(alarm -> alarm.contains(text));
    }

    private void assertNeverAdopted(String shown) throws Exception {
        killedAfterTheStart();
        var git = host.git.size();

        host.showing(shown);
        var next = agent();

        polls(loop(next), 5);
        assertThat(next.has(StartPathFixture.ID, BookPaths.UNIT)).isFalse();
        assertAlarmed("is loaded and is not picked up");
        assertThat(host.git).hasSize(git);
        assertThat(host.started).hasSize(1);
    }

    @Test
    void aStopAfterTheInvocationChanged_stopsNothing() throws Exception {
        killedAfterTheStart();
        var next = agent();

        assertThat(next.has(StartPathFixture.ID, BookPaths.UNIT)).isTrue();
        assertThat(identity(next)).contains(StopFixture.INVOCATION);
        host.showing(UnitShowFixture.adoptable("f".repeat(32), StopFixture.CGROUP));
        next.loopReplying(ProductionWiringFixture.cancelling(StartPathFixture.ID)).pollOnce().unwrap();
        assertThat(host.stops).isEmpty();
    }

    @Test
    void aRecordWithoutItsMarker_isConfirmed_beforeAnythingIsPrepared() throws Exception {
        var first = agent();

        first.grantedFrom(StartPathFixture.ID, StartPathFixture.SOURCE);
        Files.writeString(first.ticket(StartPathFixture.ID).resolve(BookPaths.SEALED), "{}");
        var next = agent();

        polls(loop(next), 3);
        assertThat(next.has(StartPathFixture.ID, BookPaths.DURABLE)).isTrue();
        assertThat(host.git).isEmpty();
        assertThat(host.started).isEmpty();
    }
}

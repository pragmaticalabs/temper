package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.AgentMain;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.HostPollSource;
import org.pragmatica.temper.v2.agent.adapter.Restarts;
import org.pragmatica.temper.v2.agent.memory.Cgroups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// #378 mechanism 3 (ruling C-378(c)): an agent that restarts again and again lists `restart-storm` in the localAlarms of its poll, so the
/// controller's alarm list shows it within minutes. Driven through the production start log (`Restarts` over a real state directory, one call per
/// start of the process) and the production poll source, read from the poll body only. The incident restarted every 9 s for 90 min.
class RestartStormAlarmTest {
    private static final Duration INCIDENT_SPACING = Duration.ofSeconds(9);
    private static final Instant T0 = Instant.parse("2026-12-15T09:48:00Z");

    /// A clock the test moves.
    private static final class Moving extends Clock {
        private Instant now = T0;

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static FakeHost pollHost(Path root) {
        return WiredFixture.quiet(root)
                           .cgroup(Cgroups.LOGIN, 3 * GIB, FakeHost.stat(0, 0, 0, 0, 0))
                           .cgroup(Cgroups.STANDING, 4 * GIB, FakeHost.stat(0, 0, 0, 0, 0));
    }

    private static List<String> polled(Path host, Restarts restarts) {
        return WiredFixture.source(pollHost(host), restarts)
                           .snapshot(1)
                           .unwrap()
                           .localAlarms();
    }

    @Test
    void restartsAtTheIncidentsSpacing_raiseTheAlarmAtTheFifthStart_inUnderAMinute(@TempDir Path state, @TempDir Path host) {
        var clock = new Moving();
        var alarmsAtStart = new ArrayList<List<String>>();

        for (var start = 1; start <= 8; start++) {
            alarmsAtStart.add(polled(host, Restarts.restarts(state, clock)));
            clock.advance(INCIDENT_SPACING);
        }

        assertThat(alarmsAtStart.subList(0, 4)).as("the first four starts").allSatisfy(alarms -> assertThat(alarms).isEmpty());
        assertThat(alarmsAtStart.get(4)).as("the fifth start, 36 s after the first").containsExactly("restart-storm: 5 starts in the last 5 min");
        assertThat(alarmsAtStart.get(7)).as("the eighth start: the count of starts, named").containsExactly("restart-storm: 8 starts in the last 5 min");
        assertThat(INCIDENT_SPACING.multipliedBy(4)).as("the alarm is up inside a minute of the first start").isLessThan(Duration.ofMinutes(1));
    }

    /// The unit's own `ExecStopPost=` line, run as systemd runs it (`%h`, `%%` and `$$` undone), with `SERVICE_RESULT` as systemd sets it.
    private static void stopped(Path home, String result) throws Exception {
        var command = Files.readAllLines(Path.of("..", "..", "ops", "v2", "agent", "temper-agent.service"))
                           .stream()
                           .filter(line -> line.startsWith("ExecStopPost=/bin/sh -c '"))
                           .map(line -> line.substring("ExecStopPost=/bin/sh -c '".length(), line.length() - 1)
                                            .replace("%h", home.toString())
                                            .replace("%%", "%")
                                            .replace("$$", "$"))
                           .findFirst()
                           .orElse("exit 9");
        var builder = new ProcessBuilder("/bin/sh", "-c", command).inheritIO();
        builder.environment().put("SERVICE_RESULT", result);
        assertThat(builder.start().waitFor()).as("the unit's ExecStopPost").isZero();
    }

    /// temper#567: an agent killed for memory shows at its next start, once: a single kill is no storm.
    @Test
    void aStopForMemory_raisesAnAlarmAtTheNextStart_forTheWindow(@TempDir Path home, @TempDir Path host) throws Exception {
        var clock = new Moving();
        var state = Files.createDirectories(home.resolve(".temper"));

        stopped(home, "oom-kill");
        var next = Restarts.restarts(state, clock);

        assertThat(polled(host, next)).containsExactly("agent-oom-killed: systemd ended the run before this one for memory");
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        assertThat(polled(host, next)).as("closed by itself").isEmpty();
        stopped(home, "success");
        assertThat(polled(host, Restarts.restarts(state, clock))).as("a stop that was asked for").isEmpty();
    }

    @Test
    void aSingleRestart_raisesNoAlarm(@TempDir Path state, @TempDir Path host) {
        var clock = new Moving();

        polled(host, Restarts.restarts(state, clock));
        clock.advance(Duration.ofHours(2));

        assertThat(polled(host, Restarts.restarts(state, clock))).isEmpty();
    }

    @Test
    void restartsSpacedWiderThanTheWindowAllowsFive_raiseNoAlarm(@TempDir Path state, @TempDir Path host) {
        var clock = new Moving();

        for (var start = 1; start <= 20; start++) {
            assertThat(polled(host, Restarts.restarts(state, clock))).as("start %d, 100 s after the one before: at most 3 in 5 min", start).isEmpty();
            clock.advance(Duration.ofSeconds(100));
        }
    }

    @Test
    void theAlarm_closesByItselfAtTheMomentTheWindowHoldsFewerThanFiveStarts(@TempDir Path state, @TempDir Path host) {
        var clock = new Moving();
        var last = Restarts.restarts(state, clock);

        for (var start = 2; start <= 6; start++) {
            clock.advance(INCIDENT_SPACING);
            last = Restarts.restarts(state, clock);
        }
        // starts at 0, 9, 18, 27, 36 and 45 s; the last poll is at 45 s
        assertThat(polled(host, last)).as("six starts in the window").containsExactly("restart-storm: 6 starts in the last 5 min");

        clock.advance(Duration.ofSeconds(263));
        assertThat(polled(host, last)).as("at 308 s the start at 0 s has left, five remain").containsExactly("restart-storm: 5 starts in the last 5 min");

        clock.advance(Duration.ofSeconds(2));
        assertThat(polled(host, last)).as("at 310 s the start at 9 s has left, four remain").isEmpty();
    }

    @Test
    void anAgentThatStartsOnceAfterTheStormEnded_startsQuiet(@TempDir Path state, @TempDir Path host) {
        var clock = new Moving();

        for (var start = 1; start <= 30; start++) {
            Restarts.restarts(state, clock);
            clock.advance(INCIDENT_SPACING);
        }
        clock.advance(Duration.ofMinutes(10));

        assertThat(polled(host, Restarts.restarts(state, clock))).as("the log keeps only the starts of the window").isEmpty();
    }

    @Test
    void aLogThatCannotBeRead_listsRestartLogFailedAndTheNextStartHealsIt(@TempDir Path state, @TempDir Path host) throws IOException {
        var clock = new Moving();

        Files.writeString(state.resolve("boots.json"), "not json");

        var blind = polled(host, Restarts.restarts(state, clock));

        assertThat(blind).as("a blind monitor says so").hasSize(1).first().asString().startsWith("restart-log-failed: ");
        assertThat(blind.getFirst().length()).as("one journal line").isLessThanOrEqualTo(200);
        clock.advance(INCIDENT_SPACING);
        assertThat(polled(host, Restarts.restarts(state, clock))).as("the log was rewritten by the start before").isEmpty();
    }

    @Test
    void aLogThatCannotBeWritten_listsRestartLogFailed(@TempDir Path root, @TempDir Path host) throws IOException {
        var notADirectory = Files.writeString(root.resolve("state"), "a file where the state directory should be");

        var alarms = polled(host, Restarts.restarts(notADirectory, new Moving()));

        assertThat(alarms).hasSize(1).first().asString().startsWith("restart-log-failed: ");
    }

    @Test
    void theLoopAgentMainBuilds_recordsEachStartAndListsTheStormFromTheFifth(@TempDir Path home) {
        var env = Map.of("TEMPER_AGENT_KEY", EntryFixtures.KEY_VALUE, "TEMPER_AGENT_HOST", "h", "HOME", home.toString(), "TEMPER_AGENT_UID", "1001", "TEMPER_AGENT_GIT_MAX", "536870912", "TEMPER_AGENT_JOB_SCRIPT", "/home/temper/.temper/agent/job.sh");
        var alarms = new ArrayList<List<String>>();

        for (var start = 1; start <= 5; start++) {
            alarms.add(((HostPollSource) AgentMain.assemble(env, MountFixture.clean(home), AgentSeams.production()).unwrap().source()).restarts().alarms());
        }

        assertThat(alarms.subList(0, 4)).as("<<the first four assemblies of one state directory>>").allSatisfy(each -> assertThat(each).isEmpty());
        assertThat(alarms.get(4)).as("<<the fifth assembly, seconds after the first>>").containsExactly("restart-storm: 5 starts in the last 5 min");
    }
}

package org.pragmatica.temper.v2.ops.update;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The drain gate of `temper-update` (#366, enforcer DRAIN: drain_gate): the #364 agent cannot read the window baselines an older agent wrote, so no ticket may be RUNNING or OFFERED on the host
/// when the agent is replaced. The gate stops the agent first, reads the book, and refuses (rc 3, nothing installed) naming each ticket; a refusal restores the agent as it was.
class UpdateDrainTest {
    @TempDir
    Path tmp;

    @Test
    void aRunningTicketRefusesNamingItWithTheDrainLinesAndInstallsNothing() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.ticket("aaaaaaaaaaaa", "accept.json", "grant.json", "unit.json");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<running rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<names the ticket and its state>>").contains("REFUSED: in-flight: aaaaaaaaaaaa RUNNING")
            .as("<<the drain lines>>").contains("temper queue").contains("temper cancel <id> --lane <lane>").contains("wait for it to seal").contains("nothing was installed");
        assertThat(fx.log("install.log")).as("<<nothing installed>>").isEmpty();
    }

    @Test
    void aRunningTicketRefusesBeforeTheMirrorAndTheBuildAndTheAgentIsNotTouched() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.ticket("aaaaaaaaaaaa", "accept.json", "grant.json");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<early rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<the early look names it>>").containsSubsequence("update: early look at the book", "REFUSED: in-flight: aaaaaaaaaaaa RUNNING")
            .as("<<no slow stage was reached>>").doesNotContain("update: mirror").doesNotContain("update: build").doesNotContain("update: drain gate");
        assertThat(fx.log("agent.log")).as("<<the agent is neither stopped nor started>>").isEmpty();
    }

    @Test
    void anUnreadableBookRefusesBeforeTheMirrorAndTheAgentIsNotTouched() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        Files.createSymbolicLink(fx.root.resolve("home/temper/.temper/tickets"), tmp.resolve("elsewhere"));

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<early unreadable rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<book unreadable named, nothing slow ran>>").contains("the host's ticket book cannot be read").doesNotContain("update: mirror");
        assertThat(fx.log("agent.log")).as("<<the agent is not touched>>").isEmpty();
    }

    @Test
    void anOfferedTicketThatIsAcceptedAndNotStartedRefuses() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.ticket("bbbbbbbbbbbb", "accept.json");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<offered rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<offered named>>").contains("in-flight: bbbbbbbbbbbb OFFERED");
        assertThat(fx.log("install.log")).as("<<nothing installed>>").isEmpty();
    }

    @Test
    void everyInFlightTicketIsNamedAndASealedOrEmptyOneIsNot() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.ticket("cccccccccccc", "accept.json", "grant.json");
        fx.ticket("dddddddddddd", "accept.json");
        fx.ticket("eeeeeeeeeeee", "accept.json", "grant.json", "record.json", "record.durable");
        fx.ticket("ffffffffffff");
        fx.ticket("not-a-ticket-id", "accept.json", "grant.json");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<several rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<both named, in id order>>").contains("in-flight: cccccccccccc RUNNING, dddddddddddd OFFERED\n")
            .as("<<sealed, empty and non-id entries are not in flight>>").doesNotContain("eeeeeeeeeeee").doesNotContain("ffffffffffff").doesNotContain("not-a-ticket-id");
    }

    @Test
    void anEmptyBookAnAbsentBookAndOnlySealedTicketsPass() throws Exception {
        for (var how : new String[] {"absent", "empty", "sealed"}) {
            var fx = new UpdateFixture(tmp.resolve(how), false);

            switch (how) {
                case "empty" -> Files.createDirectories(fx.root.resolve("home/temper/.temper/tickets"));
                case "sealed" -> fx.ticket("aaaaaaaaaaaa", "accept.json", "grant.json", "record.json", "record.durable");
                default -> { }
            }

            var r = fx.run(fx.main());

            assertThat(r.rc()).as("<<%s book rc>> %s", how, r.out()).isZero();
            assertThat(r.out()).as("<<%s book done>>", how).contains("DONE " + fx.main());
            assertThat(fx.log("install.log")).as("<<%s book installs>>", how).contains("agent-install ");
        }
    }

    @Test
    void theAgentIsStoppedBeforeTheBookIsReadAndRestoredWhenTheGateRefuses() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.put("accept-on-stop", "aaaaaaaaaaaa");  // the early look finds an empty book, so the gate is reached

        var r = fx.run(fx.main());
        var agent = fx.log("agent.log");

        assertThat(r.rc()).as("<<refused rc>> %s", r.out()).isEqualTo(3);
        assertThat(agent.lines().filter(l -> !l.equals("agent is-active")).toList()).as("<<stopped, then started again, never installed>>").containsExactly("agent stop", "agent start");
        assertThat(Files.exists(fx.state.resolve("agent-stopped"))).as("<<the agent runs again>>").isFalse();
        assertThat(fx.buildUsers()).as("<<no build user remains>>").isEmpty();
        assertThat(fx.workEntries()).as("<<no run directory remains>>").isEmpty();
    }

    @Test
    void theAgentIsStoppedBeforeTheInstallWhenTheGatePasses() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());
        var agent = fx.log("agent.log").lines().filter(l -> !l.equals("agent is-active")).toList();

        assertThat(r.rc()).as("<<pass rc>> %s", r.out()).isZero();
        assertThat(agent).as("<<stopped first, then the install restarts it; the cleanup's start is a no-op on a running unit>>").startsWith("agent stop", "agent-install restart");
    }

    @Test
    void aFailedStopOfTheAgentRefusesNothingIsReadAsEmpty() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("stop-fail");

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<stop fails rc>> %s", r.out()).isEqualTo(4);
        assertThat(fx.log("install.log")).as("<<nothing installed>>").doesNotContain("agent-install ").doesNotContain("temper-provision");
    }

    @Test
    void anUnreadableBookRefusesAndRestoresTheAgent() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on("book-unreadable-on-stop");  // the early look finds no book, so the gate is reached

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<link rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<book unreadable named>>").contains("the host's ticket book cannot be read");
        assertThat(fx.log("agent.log")).as("<<agent restored>>").contains("agent start");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"provision-fail", "install-fail-controller", "install-fail-temperd", "curl-fail"})
    void aFailedInstallAfterTheGateLeavesTheAgentStartedOnTheOldBuildNeverStopped(String failure) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.on(failure);

        var r = fx.run(fx.main());
        var agent = fx.log("agent.log").lines().filter(l -> !l.equals("agent is-active")).toList();

        assertThat(r.rc()).as("<<%s rc>> %s", failure, r.out()).isEqualTo(4);
        assertThat(agent).as("<<%s: stopped by the gate, started again by the cleanup, agent-install never ran>>", failure).containsExactly("agent stop", "agent start");
        assertThat(Files.exists(fx.state.resolve("agent-stopped"))).as("<<%s: the agent is not left stopped>>", failure).isFalse();
        assertThat(Files.exists(fx.root.resolve("home/temper/.temper/agent"))).as("<<%s: the agent link is untouched (the old build)>>", failure).isFalse();
    }

    @Test
    void aTicketTheAgentAcceptsWhileItStopsIsSeenBecauseTheBookIsReadAfterTheStop() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.put("accept-on-stop", "aaaaaaaaaaaa");  // the fake stop writes this accept.json: a gate that read the book first would miss it

        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<accept during the stop rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<the late accept is named>>").contains("in-flight: aaaaaaaaaaaa OFFERED");
        assertThat(fx.log("install.log")).as("<<nothing installed>>").isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"activating", "reloading", "deactivating", "refreshing"})
    void anAgentInAnyRunningStateIsStoppedAndRestored(String activity) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.put("activity", activity);
        fx.put("accept-on-stop", "aaaaaaaaaaaa");  // the early look finds an empty book, so the gate is reached

        var r = fx.run(fx.main());
        var agent = fx.log("agent.log").lines().filter(l -> !l.equals("agent is-active")).toList();

        assertThat(r.rc()).as("<<%s rc>> %s", activity, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<%s: the refusal is the drain gate's>> %s", activity, r.out()).contains("in-flight: aaaaaaaaaaaa OFFERED");
        assertThat(agent).as("<<%s: stopped, then restored>> %s", activity, r.out()).containsExactly("agent stop", "agent start");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"inactive", "failed"})
    void anAgentThatWasInactiveOrFailedIsStoppedAndNotStartedByTheRefusal(String activity) throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.put("activity", activity);
        fx.put("accept-on-stop", "aaaaaaaaaaaa");  // the early look finds an empty book, so the gate is reached

        var r = fx.run(fx.main());
        var agent = fx.log("agent.log").lines().filter(l -> !l.equals("agent is-active")).toList();

        assertThat(r.rc()).as("<<%s rc>> %s", activity, r.out()).isEqualTo(3);
        assertThat(agent).as("<<%s: stopped (always), never started: it was not running>>", activity).containsExactly("agent stop");
        assertThat(Files.exists(fx.root.resolve("var/lib/temper-update/agent-stopped"))).as("<<%s: no marker, nothing to recover>>", activity).isFalse();
    }

    @Test
    void aTicketDirectoryThatVanishesDuringTheScanIsSkippedAndTheOthersStillCount() throws Exception {
        var fx = new UpdateFixture(tmp, false);

        fx.ticket("aaaaaaaaaaaa", "accept.json", "grant.json");
        fx.ticket("bbbbbbbbbbbb", "accept.json", "grant.json");
        fx.ticket("cccccccccccc", "accept.json");

        var p = HermeticProcess.start(HermeticProcess.builder(List.of("/usr/bin/python3", "-I", Path.of("src", "test", "resources", "update", "book_harness.py").toAbsolutePath().toString(), UpdateFixture.SCRIPT.toString(),
                                                 fx.dir.resolve("seam.json").toString())).redirectErrorStream(true));
        var out = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).as("<<harness finished>> %s", out).isTrue();
        assertThat(out.trim()).as("<<the vanished one is skipped, the two others are found>>").isEqualTo("FLIGHT [[\"aaaaaaaaaaaa\", \"RUNNING\"], [\"cccccccccccc\", \"OFFERED\"]]");
    }

    @Test
    void theStoppedByUpdateMarkerIsWrittenBeforeTheStopAndGoneWhenTheRunEnds() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var r = fx.run(fx.main());

        assertThat(r.rc()).as("<<pass rc>> %s", r.out()).isZero();
        assertThat(Files.exists(fx.state.resolve("marker-at-stop"))).as("<<the marker existed when the agent was stopped>>").isTrue();
        assertThat(Files.exists(fx.root.resolve("var/lib/temper-update/agent-stopped"))).as("<<the marker is gone after the run>>").isFalse();
    }

    @Test
    void anAgentLeftStoppedByAKilledRunIsStartedFirstSoItsRunningTicketsCanSeal() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var state = fx.root.resolve("var/lib/temper-update");

        Files.createDirectories(state);
        Files.writeString(state.resolve("agent-stopped"), "active\n");  // what a SIGKILLed temper-update leaves after its stop
        fx.trustState();
        fx.on("agent-stopped");
        fx.ticket("aaaaaaaaaaaa", "accept.json", "grant.json");

        var r = fx.run(fx.main());
        var agent = fx.log("agent.log").lines().filter(l -> !l.equals("agent is-active")).toList();

        assertThat(r.rc()).as("<<the run still refuses its running ticket>> %s", r.out()).isEqualTo(3);
        assertThat(agent).as("<<started by the recovery; the early look refuses without stopping it>>").containsExactly("agent start");
        assertThat(Files.exists(state.resolve("agent-stopped"))).as("<<the marker is cleared>>").isFalse();
    }

    @Test
    void aStaleMarkerOfAnAgentThatWasInactiveDoesNotStartItAndIsCleared() throws Exception {
        var fx = new UpdateFixture(tmp, false);
        var state = fx.root.resolve("var/lib/temper-update");

        Files.createDirectories(state);
        Files.writeString(state.resolve("agent-stopped"), "inactive\n");  // the killed run found the agent inactive before its stop
        fx.trustState();
        fx.on("agent-stopped");
        fx.ticket("aaaaaaaaaaaa", "accept.json", "grant.json");

        var r = fx.run(fx.main());
        var agent = fx.log("agent.log").lines().filter(l -> !l.equals("agent is-active")).toList();

        assertThat(r.rc()).as("<<refuses its running ticket>> %s", r.out()).isEqualTo(3);
        assertThat(agent).as("<<no recovery start (the agent was not running); the early look refuses without touching it>>").isEmpty();
        assertThat(Files.exists(state.resolve("agent-stopped"))).as("<<the marker is cleared>>").isFalse();
    }

    @Test
    void aMarkerThatCannotBeParsedNeverStartsTheAgentAndTheRunRefusesNamingTheFile() throws Exception {
        for (var content : new String[]{"", "garbage\n"}) {
            var dir = Files.createDirectories(tmp.resolve(content.isEmpty() ? "empty" : "garbage"));
            var fx = new UpdateFixture(dir, false);
            var state = fx.root.resolve("var/lib/temper-update");

            Files.createDirectories(state);
            Files.writeString(state.resolve("agent-stopped"), content);  // a SIGKILL between truncate and write leaves the empty one
            fx.trustState();
            fx.on("agent-stopped");

            var r = fx.run(fx.main());

            assertThat(r.rc()).as("<<refused>> %s", r.out()).isNotZero();
            assertThat(r.out()).as("<<names the marker>>").contains("var/lib/temper-update/agent-stopped").contains("cannot be read");
            assertThat(fx.log("agent.log")).as("<<the agent is never started on it>>").doesNotContain("agent start");
            assertThat(Files.exists(state.resolve("agent-stopped"))).as("<<the marker stays for the owner>>").isTrue();
        }
    }

    @Test
    void theMarkerIsWrittenByRenamingAFsyncedTempFileSoItIsNeverTruncatedInPlace() throws Exception {
        var script = Files.readString(UpdateFixture.SCRIPT);
        var body = script.substring(script.indexOf("def mark_stopped"), script.indexOf("def clear_mark"));

        assertThat(body).as("<<temp file, fsync, rename, directory fsync, in that order>>")
                        .containsSubsequence("AGENT_MARK) + \".tmp\"", "os.fsync(fd)", "os.rename(tmp, ctx.p(AGENT_MARK))", "os.fsync(dfd)");
        assertThat(body).as("<<the marker path itself is never opened for writing>>").doesNotContain("os.open(ctx.p(AGENT_MARK)");
    }
}

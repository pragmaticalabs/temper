package org.pragmatica.temper.v2.agent.gc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.GcRun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.gc.GcFixture.ACK;
import static org.pragmatica.temper.v2.agent.gc.GcFixture.KEEP;

/// WP6 (TK5): a record acknowledged `keep` ago loses its workspace `ws/<id>` and its out directory `out/<id>` (out first) and keeps its ticket directory; seven days after, the ticket
/// directory goes. There is no bundle target (C-S4H-GC-POM item 1).
class WorkspaceGcTest {
    @TempDir
    Path root;

    private void collect(java.time.Instant now, GcTicket... tickets) {
        GcRun.run(root, GcPlan.plan(now, KEEP, List.of(tickets))).unwrap();
    }

    @Test
    void aRecordAcknowledgedKeepAgoLosesItsWorkspaceAndKeepsItsTicketDirectory() throws IOException {
        var workspace = GcFixture.made(root, "ws", "t1");
        var ticket = GcFixture.made(root, "tickets", "t1");

        collect(ACK.plus(KEEP), GcFixture.acked("t1"));

        assertThat(Files.exists(workspace)).isFalse();
        assertThat(Files.exists(ticket)).isTrue();
    }

    @Test
    void theOutDirectoryOfTheTicketGoesWithItsWorkspace() throws IOException {
        var out = GcFixture.made(root, "out", "t1");
        var young = GcFixture.made(root, "out", "t2");

        collect(ACK.plus(KEEP), GcFixture.acked("t1"));

        assertThat(Files.exists(out)).isFalse();
        assertThat(Files.exists(young)).isTrue();
    }

    @Test
    void theTargetsOfATicketAreOrderedOutThenJobDirectoryThenWorkspaceThenTicketDirectory() {
        assertThat(GcPlan.plan(ACK.plus(GcPlan.TICKET_LIFE), KEEP, List.of(GcFixture.acked("t1"))))
            .containsExactly(new GcTarget.Output("t1"), new GcTarget.JobDir("t1"), new GcTarget.Workspace("t1"), new GcTarget.TicketDir("t1"));
    }

    @Test
    void aWorkspaceIsKeptUntilKeepHasPassed() throws IOException {
        var workspace = GcFixture.made(root, "ws", "t1");

        collect(ACK.plus(KEEP).minusSeconds(1), GcFixture.acked("t1"));

        assertThat(Files.exists(workspace)).isTrue();
    }

    @Test
    void sevenDaysAfterTheAcknowledgementTheTicketDirectoryGoes() throws IOException {
        var ticket = GcFixture.made(root, "tickets", "t1");

        collect(ACK.plus(GcPlan.TICKET_LIFE), GcFixture.acked("t1"));

        assertThat(Files.exists(ticket)).isFalse();
    }

    @Test
    void aClockBeforeTheAcknowledgementDeletesNothing() throws IOException {
        var workspace = GcFixture.made(root, "ws", "t1");

        collect(ACK.minusSeconds(10), GcFixture.acked("t1"));

        assertThat(Files.exists(workspace)).isTrue();
    }

    // ---- #471: the job's own directory `jobs/<id>` (its temp dir `tmp`) goes with the ticket's workspace

    @Test
    void aCollectedJobsDirectoryIsGoneWithItsTempDir() throws IOException {
        var temp = Files.createDirectories(GcFixture.made(root, "jobs", "t1").resolve("tmp"));
        Files.writeString(temp.resolve("DocExample0.class"), "x");
        var other = GcFixture.made(root, "jobs", "t2");

        collect(ACK.plus(KEEP), GcFixture.acked("t1"));

        assertThat(Files.exists(root.resolve("jobs/t1"))).isFalse();
        assertThat(Files.exists(other)).as("the job of another ticket").isTrue();
    }

    @Test
    void aRunningJobsDirectoryIsKept() throws IOException {
        var temp = Files.createDirectories(GcFixture.made(root, "jobs", "t1").resolve("tmp"));
        Files.writeString(temp.resolve("scratch"), "x");

        collect(ACK.plus(KEEP), GcFixture.unsettled("t1", org.pragmatica.lang.Option.none()));

        assertThat(Files.exists(temp.resolve("scratch"))).isTrue();
    }

    @Test
    void aJobsDirectoryIsKeptUntilKeepHasPassed() throws IOException {
        var job = GcFixture.made(root, "jobs", "t1");

        collect(ACK.plus(KEEP).minusSeconds(1), GcFixture.acked("t1"));

        assertThat(Files.exists(job)).isTrue();
    }
}

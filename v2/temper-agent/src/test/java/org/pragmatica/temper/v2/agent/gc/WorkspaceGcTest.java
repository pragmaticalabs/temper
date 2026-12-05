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

/// WP6 (TK5): a record acknowledged `keep` ago loses its workspace and keeps its ticket directory; seven days after, the ticket
/// directory goes; a bundle goes seven days after the last ticket naming it was sealed, and not while one is still live.
class WorkspaceGcTest {
    @TempDir
    Path root;

    private void collect(java.time.Instant now, GcTicket... tickets) {
        GcRun.run(root, GcPlan.plan(now, KEEP, List.of(tickets))).unwrap();
    }

    @Test
    void aRecordAcknowledgedKeepAgoLosesItsWorkspaceAndKeepsItsTicketDirectory() throws IOException {
        var workspace = GcFixture.made(root, "workspaces", "t1");
        var ticket = GcFixture.made(root, "tickets", "t1");

        collect(ACK.plus(KEEP), GcFixture.acked("t1", "b1"));

        assertThat(Files.exists(workspace)).isFalse();
        assertThat(Files.exists(ticket)).isTrue();
    }

    @Test
    void aWorkspaceIsKeptUntilKeepHasPassed() throws IOException {
        var workspace = GcFixture.made(root, "workspaces", "t1");

        collect(ACK.plus(KEEP).minusSeconds(1), GcFixture.acked("t1", "b1"));

        assertThat(Files.exists(workspace)).isTrue();
    }

    @Test
    void sevenDaysAfterTheAcknowledgementTheTicketDirectoryGoes() throws IOException {
        var ticket = GcFixture.made(root, "tickets", "t1");

        collect(ACK.plus(GcPlan.TICKET_LIFE), GcFixture.acked("t1", "b1"));

        assertThat(Files.exists(ticket)).isFalse();
    }

    @Test
    void aBundleNamedByAStillLiveTicketIsKeptAndGoesSevenDaysAfterTheLastNamingTicketWasSealed() throws IOException {
        var bundle = GcFixture.made(root, "bundles", "b1");
        var late = GcTicket.gcTicket("t2", org.pragmatica.lang.Option.some(ACK), org.pragmatica.lang.Option.some(ACK.plusSeconds(3600)),
                                     org.pragmatica.lang.Option.some("b1"));

        collect(ACK.plus(GcPlan.TICKET_LIFE).plusSeconds(60), GcFixture.acked("t1", "b1"), GcFixture.live("t3", "b1"));
        assertThat(Files.exists(bundle)).isTrue();

        collect(ACK.plus(GcPlan.TICKET_LIFE).plusSeconds(3599), GcFixture.acked("t1", "b1"), late);
        assertThat(Files.exists(bundle)).isTrue();

        collect(ACK.plus(GcPlan.TICKET_LIFE).plusSeconds(3600), GcFixture.acked("t1", "b1"), late);
        assertThat(Files.exists(bundle)).isFalse();
    }

    @Test
    void aClockBeforeTheAcknowledgementDeletesNothing() throws IOException {
        var workspace = GcFixture.made(root, "workspaces", "t1");

        collect(ACK.minusSeconds(10), GcFixture.acked("t1", "b1"));

        assertThat(Files.exists(workspace)).isTrue();
    }
}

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

/// WP6 (TK5): a record acknowledged `keep` ago loses its workspace `ws/<id>` and keeps its ticket directory; seven days after, the ticket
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
}

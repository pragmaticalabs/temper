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

/// A ticket whose acknowledgement is unknown (never received, or unreadable) is never deleted, whatever the clock says, and
/// the bundle it names stays with it (G16).
class GcNeverTouchesUnackedTest {
    @TempDir
    Path root;

    @Test
    void anUnackedTicketKeepsItsWorkspaceItsDirectoryAndItsBundleForever() throws IOException {
        var workspace = GcFixture.made(root, "workspaces", "t1");
        var ticket = GcFixture.made(root, "tickets", "t1");
        var bundle = GcFixture.made(root, "bundles", "b1");
        var forever = ACK.plus(java.time.Duration.ofDays(3650));

        GcRun.run(root, GcPlan.plan(forever, KEEP, List.of(GcFixture.unacked("t1", "b1")))).unwrap();

        assertThat(Files.exists(workspace)).isTrue();
        assertThat(Files.exists(ticket)).isTrue();
        assertThat(Files.exists(bundle)).isTrue();
    }

    @Test
    void aBundleNamedByAnAckedAndAnUnackedTicketIsKept() throws IOException {
        var bundle = GcFixture.made(root, "bundles", "b1");
        var forever = ACK.plus(java.time.Duration.ofDays(3650));

        GcRun.run(root, GcPlan.plan(forever, KEEP, List.of(GcFixture.acked("t1", "b1"), GcFixture.unacked("t2", "b1")))).unwrap();

        assertThat(Files.exists(bundle)).isTrue();
    }
}

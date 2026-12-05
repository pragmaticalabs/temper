package org.pragmatica.temper.v2.agent.gc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.GcRun;

import static org.assertj.core.api.Assertions.assertThat;

/// A target whose name climbs out of its directory (`..`, a separator, an absolute path) deletes nothing outside the root, and
/// nothing at all: the run fails before the first delete. A symlink is removed as a link; what it points at survives.
class GcConfinedTest {
    @TempDir
    Path root;

    @TempDir
    Path outside;

    @Test
    void aTicketIdWithDotDotDeletesNothingOutsideTheRoot() throws IOException {
        var victim = Files.createDirectories(outside.resolve("victim"));
        var inside = GcFixture.made(root, "workspaces", "t1");
        var climbing = "../../" + outside.getFileName() + "/victim";

        var result = GcRun.run(root, List.of(new GcTarget.Workspace("t1"), new GcTarget.Workspace(climbing)));

        assertThat(result.isFailure()).isTrue();
        assertThat(Files.exists(victim)).isTrue();
        assertThat(Files.exists(inside)).isTrue();
    }

    @Test
    void anAbsoluteNameAndAnEmptyNameAreRefused() throws IOException {
        var victim = Files.createDirectories(outside.resolve("victim"));

        assertThat(GcRun.run(root, List.of(new GcTarget.TicketDir(victim.toString()))).isFailure()).isTrue();
        assertThat(GcRun.run(root, List.of(new GcTarget.TicketDir(""))).isFailure()).isTrue();
        assertThat(Files.exists(victim)).isTrue();
    }

    @Test
    void aSymlinkedWorkspaceIsRemovedAsALinkAndItsTargetSurvives() throws IOException {
        var target = GcFixture.made(outside, "data", "keep");
        Files.createDirectories(root.resolve("workspaces"));
        Files.createSymbolicLink(root.resolve("workspaces").resolve("t1"), target);

        GcRun.run(root, List.of(new GcTarget.Workspace("t1"))).unwrap();

        assertThat(Files.exists(root.resolve("workspaces").resolve("t1"), java.nio.file.LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(Files.exists(target.resolve("f"))).isTrue();
    }

    @Test
    void aTargetThatIsNotThereIsNotAnError() {
        assertThat(GcRun.run(root, List.of(new GcTarget.Workspace("gone"))).isSuccess()).isTrue();
    }
}

package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class BundleSourceTest {
    @TempDir
    Path root;

    @Test
    void aBundleIsUnbundledAndTheWorkspaceStandsAtTheSha() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(Files.readString(fx.ws.resolve("a.txt"))).isEqualTo("aaa\n");
        assertThat(fx.file("source-check")).startsWith("HEAD " + fx.sha);
        assertThat(fx.file("trace")).startsWith("unbundle\nworktree\nverify\nconfig-check\n");
    }

    @Test
    void aShaThatIsNotTheFullHeadIsAHeadMismatchAndMavenNeverRuns() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var abbreviated = fx.sha.substring(0, 12);

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", abbreviated, "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(4);
        assertThat(SourceCheckReader.read(abbreviated, fx.file("source-check")).unwrap()).isEqualTo(SourceOutcome.HEAD_MISMATCH);
        assertThat(fx.calls()).isEmpty();
    }

    @Test
    void aCheckoutThatLeavesTheTreeModifiedIsDirtyAndMavenNeverRuns() throws Exception {
        var fx = new JobFixture(root, Map.of(".gitattributes", "a.txt filter=x\n"));
        fx.bundled();
        JobFixture.git(fx.mirror, "config", "filter.x.smudge", "tr a b");

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(4);
        assertThat(SourceCheckReader.read(fx.sha, fx.file("source-check")).unwrap()).isEqualTo(SourceOutcome.DIRTY);
        assertThat(fx.calls()).isEmpty();
    }

    @Test
    void aBundleThatDoesNotApplyIsAFetchFailureNotAWorkspace() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        Files.writeString(fx.bundle, "not a bundle");

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--", "test");

        assertThat(done.exit()).isEqualTo(4);
        assertThat(fx.file("source-failed")).isEqualTo("fetch-failed\n");
        assertThat(Files.exists(fx.ws)).isFalse();
        assertThat(fx.calls()).isEmpty();
    }
}

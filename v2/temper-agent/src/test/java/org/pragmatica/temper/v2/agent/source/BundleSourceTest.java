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

        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("source-head")).isEqualTo(fx.sha + "\n");
        assertThat(fx.file("source-dirty")).isEqualTo("0\n");
        assertThat(Files.exists(fx.ws.resolve("a.txt"))).isTrue();
        assertThat(Files.readString(fx.ws.resolve("a.txt"))).isEqualTo("aaa\n");
        assertThat(fx.file("trace")).startsWith("unbundle\nworktree\nverify\nconfig-check\n");
    }

    @Test
    void aShaThatIsNotFortyLowercaseHexIsAUsageErrorBeforeAnyGitCall() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.phase("prepare", fx.sha.substring(0, 12), Map.of(), "--bundle", fx.bundle.toString());
        var upper = fx.phase("prepare", fx.sha.toUpperCase(), Map.of(), "--bundle", fx.bundle.toString());

        assertThat(done.exit()).as(done.output()).isEqualTo(2);
        assertThat(upper.exit()).isEqualTo(2);
        assertThat(Files.exists(fx.ws)).isFalse();
        assertThat(fx.file("trace")).isEmpty();
    }

    @Test
    void aHeadThatIsNotTheShaIsReportedAsFactsAndTheReaderAloneJudgesItAndNoMavenRuns() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var other = "f".repeat(40);

        var done = fx.job(Map.of("FAKE_HEAD", other), "--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("source-head")).isEqualTo(other + "\n");
        assertThat(done.verdict()).isEqualTo(SourceOutcome.HEAD_MISMATCH);
        assertThat(fx.calls()).isEmpty();
        assertThat(fx.everything() + done.output()).doesNotContain("mismatch", "dirty", "verdict", "refused");
    }

    @Test
    void aCheckoutThatLeavesTheTreeModifiedIsDirtyAndMavenNeverRuns() throws Exception {
        var fx = new JobFixture(root, Map.of(".gitattributes", "a.txt filter=x\n"));
        fx.bundled();
        JobFixture.git(fx.mirror, "config", "filter.x.smudge", "tr a b");

        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(done.verdict()).isEqualTo(SourceOutcome.DIRTY);
        assertThat(fx.everything() + done.output()).doesNotContain("mismatch", "dirty", "verdict");
        assertThat(fx.calls()).isEmpty();
    }

    @Test
    void aBundleThatDoesNotApplyIsAFetchFailureNotAWorkspace() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        Files.writeString(fx.bundle, "not a bundle");

        var done = fx.job("--bundle", fx.bundle.toString(), "--", "test");

        assertThat(done.exit()).isEqualTo(4);
        assertThat(fx.file("source-failed")).isEqualTo("fetch-failed\n");
        assertThat(Files.exists(fx.ws)).isFalse();
        assertThat(fx.calls()).isEmpty();
    }
}

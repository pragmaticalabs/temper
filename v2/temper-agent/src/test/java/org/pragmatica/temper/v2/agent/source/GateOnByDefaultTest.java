package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class GateOnByDefaultTest {
    @TempDir
    Path root;

    @Test
    void aBundleSourceRunsTheGateBeforeTheRun() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).hasSize(2);
        assertThat(fx.calls().get(0)).contains("license:check");
        assertThat(fx.calls().get(1)).contains("ARGS=-B test");
        assertThat(fx.file("gate")).isEqualTo("ran\n");
    }

    @Test
    void aFailingGateStopsTheJobBeforeAnyRun() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(Map.of("STUB_LICENSE_FAIL", "1"), "--bundle", fx.bundle.toString(), "--sha", fx.sha, "--", "test");

        assertThat(done.exit()).as(done.output()).isEqualTo(5);
        assertThat(fx.calls()).hasSize(1);
        assertThat(fx.file("gate")).isEqualTo("ran\n");
        assertThat(fx.file("tree-changed")).isEmpty();
    }

    @Test
    void aShaSourceHasNoGate() throws Exception {
        var fx = new JobFixture(root, Map.of()).mirrored();

        var done = fx.job("--sha", fx.sha, "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).hasSize(1);
        assertThat(fx.file("gate")).isEqualTo("none\n");
        assertThat(fx.file("trace")).startsWith("fetch\nworktree\n");
    }
}

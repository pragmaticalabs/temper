package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class NoGateRecordedTest {
    @TempDir
    Path root;

    @Test
    void noGateSkipsTheGateStepAndRecordsIt() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job("--bundle", fx.bundle.toString(), "--sha", fx.sha, "--no-gate", "--runs", "2", "--", "test");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).hasSize(2).allSatisfy(call -> assertThat(call).doesNotContain("license:check"));
        assertThat(fx.file("gate")).isEqualTo("skipped\n");
        assertThat(fx.file("trace")).doesNotContain("gate");
        assertThat(fx.file("runs/1/exit")).isEqualTo("0\n");
        assertThat(fx.file("runs/2/exit")).isEqualTo("0\n");
    }
}

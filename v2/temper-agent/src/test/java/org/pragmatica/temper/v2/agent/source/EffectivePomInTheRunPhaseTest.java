package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM item 2: the effective POM is produced by the confined unit, not by the agent. The run phase of `job.sh` runs the step the agent handed it as `--pom-arg` tokens (one `mvn` call, with no
/// `MAVEN_ARGS` of the spec), after the gate and before the runs, and records its exit in `<out>/pom-exit`. The agent only reads the file the step wrote.
class EffectivePomInTheRunPhaseTest {
    private static final String GOAL = "org.apache.maven.plugins:maven-help-plugin:3.5.1:effective-pom";

    @TempDir
    Path root;

    private String[] pomStep(JobFixture fx, String... tail) {
        var step = new java.util.ArrayList<>(java.util.List.of("--pom-arg", "-B", "--pom-arg", GOAL, "--pom-arg", "-Doutput=" + fx.ws + "/.home/.temper/effective-pom-t1.xml"));

        step.addAll(java.util.List.of(tail));
        return step.toArray(String[]::new);
    }

    private static String[] with(String[] step, String... rest) {
        var all = new java.util.ArrayList<>(java.util.List.of(step));

        all.addAll(java.util.List.of(rest));
        return all.toArray(String[]::new);
    }

    @Test
    void theRunPhaseRunsTheEffectivePomStepOnceAfterTheGateAndBeforeTheRuns() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(with(pomStep(fx), "--bundle", fx.bundle.toString(), "--runs", "2", "--", "test"));

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).as("gate, the pom step, two runs").hasSize(4);
        assertThat(fx.calls().get(0)).contains("license:check");
        assertThat(fx.calls().get(1)).as("the pom step carries no MAVEN_ARGS of the spec").contains("MAVEN_ARGS= ARGS=-B " + GOAL + " -Doutput=");
        assertThat(fx.calls().get(2)).contains("ARGS=-B test");
        assertThat(fx.file("trace")).contains("gate\npom\nrun\nrun\n");
        assertThat(fx.file("pom-exit")).isEqualTo("0\n");
        assertThat(Files.readString(fx.ws.resolve(".home/.temper/effective-pom-t1.xml"))).isEqualTo("<projects/>\n");
    }

    @Test
    void aShaSourceRunsThePomStepToo() throws Exception {
        var fx = new JobFixture(root, Map.of()).mirrored();

        var done = fx.job(with(pomStep(fx), "--", "test"));

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.calls()).as("the pom step and the run").hasSize(2);
        assertThat(fx.file("pom-exit")).isEqualTo("0\n");
    }

    @Test
    void aFailingPomStepIsRecordedAndTheRunsStillHappen() throws Exception {
        var fx = new JobFixture(root, Map.of()).mirrored();

        var done = fx.job(Map.of("STUB_POM_FAIL", "1"), with(pomStep(fx), "--", "test"));

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("pom-exit")).isEqualTo("3\n");
        assertThat(fx.ws.resolve(".home/.temper/effective-pom-t1.xml")).doesNotExist();
        assertThat(fx.file("runs/1/exit")).isEqualTo("0\n");
    }
}

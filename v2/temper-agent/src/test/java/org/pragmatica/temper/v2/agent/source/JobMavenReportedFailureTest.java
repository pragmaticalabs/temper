package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #404: `-fn`/`-fae` make Maven exit 0 over a reported failure, so the exit alone cannot be the verdict's input. `job.sh` reads the main run's log: `BUILD FAILURE`, or a reactor row `FAILURE`/`SKIPPED`, ends the job
/// with exit 9 and `<out>/maven-reported-failure`, whatever Maven's own exit was. A log with neither (BUILD SUCCESS), and a run Maven already failed (exit 6), read as before.
class JobMavenReportedFailureTest {
    private static final String TICKET_SHAPE = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO]
        [INFO] jbct-parser ........................................ SKIPPED
        [INFO] jbct-maven-plugin .................................. SKIPPED
        [INFO] ------------------------------------------------------------------------
        [INFO] BUILD FAILURE
        [INFO] ------------------------------------------------------------------------""";
    private static final String SUCCESS = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] BUILD SUCCESS""";
    private static final String FAE_ONE_FAILURE = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] app ................................................ FAILURE [  0.4 s]
        [INFO] BUILD SUCCESS""";

    @TempDir
    Path root;

    private JobFixture.Done run(String log, String... args) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var all = new String[args.length + 3];

        all[0] = "--bundle";
        all[1] = fx.bundle.toString();
        all[2] = "--";
        System.arraycopy(args, 0, all, 3, args.length);
        var done = fx.job(Map.of("STUB_LOG", log), all);

        return new JobFixture.Done(done.exit(), done.output() + "\n--FILE--\n" + fx.file("maven-reported-failure"), null);
    }

    @Test
    void exit0WithBuildFailureAndEverySkippedModuleIsExit9() throws Exception {
        var done = run(TICKET_SHAPE, "-fn", "-DskipTests", "install");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("Maven reported BUILD FAILURE with exit 0");
    }

    @Test
    void failAtEndWithOneFailureRowIsExit9() throws Exception {
        var done = run(FAE_ONE_FAILURE, "-fae", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("Maven reported a FAILURE or SKIPPED module with exit 0");
    }

    @Test
    void failNeverWithBuildSuccessIsExit0() throws Exception {
        var done = run(SUCCESS, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(done.output()).doesNotContain("Maven reported");
    }

    @Test
    void aNonZeroMvnExitIsStillExit6() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(Map.of("STUB_LOG", TICKET_SHAPE, "STUB_FAIL_ON", "install"), "--bundle", fx.bundle.toString(), "--", "install");

        assertThat(done.exit()).as(done.output()).isEqualTo(6);
        assertThat(fx.file("maven-reported-failure")).isEmpty();
    }
}

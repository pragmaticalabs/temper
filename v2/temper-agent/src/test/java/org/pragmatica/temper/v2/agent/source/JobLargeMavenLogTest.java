package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #477: `job.sh` reads the main run's log after Maven exits (the outer summary, for the failed-module names and for an exit-0 report); that reading
/// is linear in the log. The ticket's log was 44 MB with its one Reactor Summary 48 lines from the end, and a read that copied everything-so-far per
/// line never reached `step status`: a green build sealed FAILED(timeout) at the run deadline with its host slot held. The job here is killed at
/// [#LIMIT], so a regression fails this test in a minute and cannot hold the slot.
class JobLargeMavenLogTest {
    /// MARKED GUESS: the fixed read takes well under a second on a 40 MB log (a grep and a tail over the file); the job's other steps here are a
    /// stub mvn and a git clone of one file. 60 s is the bound the measured time on the host (in the report) stays 10x under.
    private static final Duration LIMIT = Duration.ofSeconds(60);
    private static final int LINES = 310_000;
    private static final String LINE = "[INFO] Running org.example.module.SomeVeryLongTestClassNameForPadding.methodNumber%06d, Tests run: 1, Failures: 0, Errors: 0, Skipped: 0\n";
    private static final String NESTED = """
        [INFO] Reactor Summary for nested 1.0:
        [INFO] inner ............................................. FAILURE [  0.4 s]
        [INFO] BUILD FAILURE
        """;
    private static final String OUTER_SUCCESS = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] app-tests .......................................... SUCCESS [  0.4 s]
        [INFO] BUILD SUCCESS
        """;
    private static final String OUTER_FAILURE = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] app-tests .......................................... FAILURE [  0.4 s]
        [INFO] BUILD SUCCESS
        """;

    @TempDir
    Path root;

    /// [#LINES] log lines with the `nested` summary in the middle and `outer` after them.
    private Path bigLog(String nested, String outer) throws IOException {
        var log = root.resolve("big-mvn.log");

        try (var writer = Files.newBufferedWriter(log)) {
            for (var i = 0; i < LINES; i++) {
                writer.write(LINE.formatted(i));

                if (i == LINES / 2) {
                    writer.write(nested);
                }
            }

            writer.write(outer);
        }

        return log;
    }

    private JobFixture.Done runBig(Path log) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var env = Map.of("STUB_LOG_FILE", log.toString());
        var prepared = fx.phase("prepare", fx.sha, env, "--bundle", fx.bundle.toString(), "--", "-fn", "verify");
        var done = fx.phaseWithin(LIMIT, "run", fx.sha, env, "--bundle", fx.bundle.toString(), "--", "-fn", "verify");

        assertThat(prepared.exit()).as(prepared.output()).isZero();

        return new JobFixture.Done(done.exit(), done.output() + "\n--TRACE--\n" + fx.file("trace") + "--FILE--\n" + fx.file("maven-reported-failure"), null);
    }

    @Test
    void aGreenBuildWithAFortyMegabyteLogReachesTheStatusStepWithinTheBound() throws Exception {
        var log = bigLog(NESTED, OUTER_SUCCESS);

        assertThat(Files.size(log)).as("the generated log is the ticket's size").isGreaterThan(40_000_000L);
        var started = System.nanoTime();
        var done = runBig(log);
        var took = Duration.ofNanos(System.nanoTime() - started);

        System.out.println("w477 big-log job took " + took.toMillis() + " ms");
        assertThat(done.exit()).as("exit -1 = killed at the %s limit; took %s; %s".formatted(LIMIT, took, done.output())).isZero();
        assertThat(done.output()).as("the trace reaches the last step").contains("--TRACE--\n").contains("\nstatus\n");
    }

    @Test
    void theOuterSummaryAtTheEndOfAFortyMegabyteLogNamesItsFailureNotTheNestedOne() throws Exception {
        var done = runBig(bigLog(NESTED, OUTER_FAILURE));

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("FAILURE modules: app-tests").doesNotContain("inner");
    }
}

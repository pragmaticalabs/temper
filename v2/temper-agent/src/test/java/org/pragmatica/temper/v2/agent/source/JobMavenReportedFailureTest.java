package org.pragmatica.temper.v2.agent.source;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Stream;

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
        [INFO] app-tests .......................................... FAILURE [  0.4 s]
        [INFO] terra-example-app-tests ............................ FAILURE [  0.9 s]
        [INFO] docs ............................................... SKIPPED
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
        var done = run(TICKET_SHAPE, "-B", "-fn", "-DskipTests", "-pl", "jbct/jbct-maven-plugin,jbct/jbct-parser,!.", "-am", "install", "org.pragmatica-lite:jbct-maven-plugin:check");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("Maven reported BUILD FAILURE with exit 0").doesNotContain("FAILURE modules");
    }

    @Test
    void failNeverWithTwoFailureRowsAndExit0IsExit9AndNamesBoth() throws Exception {
        var done = run(FAE_ONE_FAILURE, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("Maven reported a FAILURE or SKIPPED module with exit 0 (--fail-never or --fail-at-end); FAILURE modules: app-tests, terra-example-app-tests");
    }

    @Test
    void failAtEndWithTwoFailureRowsExits1AsMavenDoesAndNamesBothInExit6() throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();

        var done = fx.job(Map.of("STUB_LOG", FAE_ONE_FAILURE, "STUB_FAIL_ON", "verify"), "--bundle", fx.bundle.toString(), "--", "-fae", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(6);
        assertThat(fx.file("runs/1/exit")).isEqualTo("1\n");
        assertThat(fx.file("maven-reported-failure")).isEqualTo("Maven exited non-zero; FAILURE modules: app-tests, terra-example-app-tests\n");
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
        assertThat(fx.file("maven-reported-failure")).as("the ticket-shape log names no FAILURE module").isEmpty();
    }

    @Test
    void aOneDotFailureRowUnderBuildSuccessIsExit9AndNamed() throws Exception {
        var log = """
            [INFO] Reactor Summary for parent 1.0:
            [INFO] core ............................................... SUCCESS [  1.2 s]
            [INFO] a-very-long-module-name-that-eats-the-padding-of-the-row . FAILURE [  0.4 s]
            [INFO] BUILD SUCCESS""";

        var done = run(log, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("FAILURE modules: a-very-long-module-name-that-eats-the-padding-of-the-row");
    }

    @Test
    void aSkippedOnlyRowUnderBuildSuccessIsExit9() throws Exception {
        var log = """
            [INFO] Reactor Summary for parent 1.0:
            [INFO] core ............................................... SUCCESS [  1.2 s]
            [INFO] docs ............................................... SKIPPED
            [INFO] BUILD SUCCESS""";

        var done = run(log, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("Maven reported a FAILURE or SKIPPED module with exit 0").doesNotContain("FAILURE modules");
    }

    @Test
    void aNestedFailureSummaryBeforeAnOuterSuccessStaysExit0() throws Exception {
        var log = """
            [INFO] Reactor Summary for nested 1.0:
            [INFO] inner ............................................. FAILURE [  0.4 s]
            [INFO] BUILD FAILURE
            """ + SUCCESS;

        var done = run(log, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(done.output()).doesNotContain("Maven reported");
    }

    @Test
    void aNestedSuccessSummaryBeforeAnOuterFailureIsStillExit9AndNamesOnlyTheOuterRows() throws Exception {
        var log = """
            [INFO] Reactor Summary for nested 1.0:
            [INFO] inner ............................................. FAILURE [  0.4 s]
            [INFO] BUILD SUCCESS
            """ + FAE_ONE_FAILURE;

        var done = run(log, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("FAILURE modules: app-tests, terra-example-app-tests").doesNotContain("inner");
    }

    @Test
    void aSingleModuleNestedBuildFailureBeforeTheOuterSuccessStaysExit0() throws Exception {
        var log = "[INFO] BUILD FAILURE\n[INFO] BUILD SUCCESS";

        var done = run(log, "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isZero();
    }

    @Test
    void crlfLineEndingsAreReadLikeLf() throws Exception {
        var done = run(FAE_ONE_FAILURE.replace("\n", "\r\n"), "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("FAILURE modules: app-tests, terra-example-app-tests");
    }

    @Test
    void crlfBuildFailureAndBareSkippedRowsOnlyMatchOnceTheCrIsStripped() throws Exception {
        var done = run(TICKET_SHAPE.replace("\n", "\r\n"), "-fn", "verify");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("Maven reported BUILD FAILURE with exit 0");
    }

    private JobFixture.Done selected(Map<String, String> env, String... flags) throws Exception {
        var fx = new JobFixture(root, Map.of()).bundled();
        var head = Stream.concat(Stream.of("--bundle", fx.bundle.toString()), Arrays.stream(flags));
        var all = Stream.concat(head, Stream.of("--", "-B", "test", "-Dtest=B")).toArray(String[]::new);
        var done = fx.job(env, all);

        return new JobFixture.Done(done.exit(), done.output() + "\n--FILE--\n" + fx.file("maven-reported-failure"), null);
    }

    @Test
    void aTestsSelectionThatReportsNoTestcaseEndsWithExit9AndSaysSo() throws Exception {
        var done = selected(Map.of(), "--require-testcases");

        assertThat(done.exit()).as(done.output()).isEqualTo(9);
        assertThat(done.output()).contains("No test matched --tests");
    }

    @Test
    void aTestsSelectionWithATestcasePasses() throws Exception {
        var done = selected(Map.of("STUB_REPORT_ON", "test"), "--require-testcases", "--runs", "2");

        assertThat(done.exit()).as(done.output()).isZero();
    }

    @Test
    void withoutTheFlagARunWithNoTestcasePasses() throws Exception {
        var done = selected(Map.of());

        assertThat(done.exit()).as(done.output()).isZero();
    }
}

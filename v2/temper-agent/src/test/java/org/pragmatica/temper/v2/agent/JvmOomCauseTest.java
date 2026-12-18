package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.protocol.record.Exit;

import static org.assertj.core.api.Assertions.assertThat;


/// #484, red first (stage A): a JVM `OutOfMemoryError` in the build's own log, under a non-zero exit, leads the cause with `oom-jvm` (the channel `deps-unresolved` uses: the leading reason of `TicketRecord.cause`; the carrier is a MARKED GUESS, lane B may move it).
/// The fixture `oom-jvm/javac-oome-xtp6i7fkwwh7.log` is a trimmed real excerpt of ticket xtp6i7fkwwh7 (pragmatica `-pl aether/slice -am test`, a mutate control, exit 16): javac's in-process `OutOfMemoryError: Java heap space` at line 1374 of 1672, BEFORE the
/// last `Reactor Summary` (line 1620); after the summary Maven says only `Compilation failure`. So the signal is read from the WHOLE log, never from `job.sh`'s `maven_outer` cut.
/// Must-nots: an exit 0 never reads it (a test that asserts on the text passes), and a test-printed `OutOfMemoryError` under a failing build (the real tickets h5justctgcx9 and vnk22t9zxows, exit 6: `java.lang.OutOfMemoryError: continueOn test: fatal`, not a JVM message) is no `oom-jvm`.
class JvmOomCauseTest {
    private static final String MODULES = "Maven exited non-zero; FAILURE modules: app";

    /// The real h5justctgcx9 shape: a test (`PromiseContinueOnTest`) throws an `OutOfMemoryError` on purpose and the logger prints it; the build then fails for an unrelated compile error.
    private static final String TEST_PRINTED = """
        [INFO] Running org.pragmatica.lang.PromiseContinueOnTest
        16:27:58.924 [main] ERROR o.p.l.Promise.escaped() - Throwable escaped onResult continuation at org.junit.jupiter.api.AssertThrows.assertThrows(AssertThrows.java:53): java.lang.OutOfMemoryError: continueOn test: fatal
        java.lang.OutOfMemoryError: continueOn test: fatal
        \tat org.pragmatica.lang.PromiseContinueOnTest.exhaust(PromiseContinueOnTest.java:209) ~[test-classes/:?]
        [INFO] Tests run: 71, Failures: 0, Errors: 0, Skipped: 0
        [INFO] Reactor Summary for Pragmatica 1.0.0-rc5:
        [INFO] Pragmatica Lite Storage ............................ FAILURE [  0.924 s]
        [INFO] BUILD FAILURE
        [ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.15.0:compile (default-compile) on project storage: Compilation failure
        """;

    @TempDir
    Path root;

    private static String javacOome() {
        try (var in = JvmOomCauseTest.class.getResourceAsStream("/oom-jvm/javac-oome-xtp6i7fkwwh7.log")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private RunFindingsFixture buildLog(String log) {
        var fx = new RunFindingsFixture(root).marked();

        ReportFixture.text(fx.workspace.resolve("pom.xml"), "<project/>");
        ReportFixture.text(fx.out.resolve("runs").resolve("1").resolve("mvn.log"), log);

        return fx;
    }

    private RunFindingsFixture mutateLog(String log) {
        var fx = new RunFindingsFixture(root).marked();

        ReportFixture.text(fx.workspace.resolve("pom.xml"), "<project/>");
        ReportFixture.text(fx.out.resolve("mutate.log"), log);

        return fx;
    }

    private Option<String> cause(int rc) {
        return ReportFindings.reportFindings(root.resolve("ws"), root.resolve("out"), _ -> {}).cause(RunFindingsFixture.ID, Exit.Exited.exited(rc));
    }

    /// RED at b0538997b: the cause is `Maven exited non-zero; FAILURE modules: app` (exit 6) with no `oom-jvm`.
    @Test
    void aBuildExit6WhoseLogHoldsTheJavacOomeLeadsTheCauseWithOomJvm() {
        var fx = buildLog(javacOome());

        ReportFixture.text(fx.out.resolve("maven-reported-failure"), MODULES + "\n");

        assertThat(cause(6).or("")).startsWith("oom-jvm");
        assertThat(cause(6).or("")).endsWith(MODULES);
    }

    /// RED at b0538997b: exit 9 reads the same log and names no `oom-jvm`.
    @Test
    void aBuildExit9WhoseLogHoldsTheJavacOomeLeadsTheCauseWithOomJvm() {
        var fx = buildLog(javacOome());

        ReportFixture.text(fx.out.resolve("maven-reported-failure"), "Maven reported BUILD FAILURE with exit 0\n");

        assertThat(cause(9).or("")).startsWith("oom-jvm");
    }

    /// RED at b0538997b: the five real tickets of 2026-12-18 were all mutate controls (exit 16, `mutate.log`); the cause is none there today.
    @Test
    void aMutateControlExit16WhoseMutateLogHoldsTheJavacOomeLeadsTheCauseWithOomJvm() {
        mutateLog(javacOome());

        assertThat(cause(16).or("")).startsWith("oom-jvm");
    }

    /// MUST-NOT (passes at base, pins the CTO ruling): the same log under exit 0 carries no cause at all; a passing run that asserts on OOME text keeps its verdict and cause.
    @Test
    void theSameLogUnderExit0CarriesNoCause() {
        buildLog(javacOome());

        assertThat(cause(0)).isEqualTo(Option.none());
    }

    /// MUST-NOT (passes at base, binds lane B's pattern): a test-printed `OutOfMemoryError` (not a JVM-generated message) in a build that failed for another reason is not `oom-jvm`; a reader keyed on `java.lang.OutOfMemoryError` alone would flip real tickets h5justctgcx9 and vnk22t9zxows.
    @Test
    void aTestPrintedOomeInAFailingBuildIsNotOomJvm() {
        buildLog(TEST_PRINTED);

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }
}

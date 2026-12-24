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
        return fixture("javac-oome-xtp6i7fkwwh7.log");
    }

    private static String fixture(String name) {
        try (var in = JvmOomCauseTest.class.getResourceAsStream("/oom-jvm/" + name)) {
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
        return ReportFindings.reportFindings(root.resolve("ws"), root.resolve("out"), _ -> {}).cause(RunFindingsFixture.ID, Option.none(), Exit.Exited.exited(rc));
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

    /// #577: the bootstrap pre-step is a Maven run too; its log is `bootstrap.log`, and without the message the cause stays `bootstrap`.
    @Test
    void aBootstrapExit8WhoseLogHoldsTheJavacOomeLeadsTheCauseWithOomJvm() {
        var fx = new RunFindingsFixture(root).marked();

        ReportFixture.text(fx.out.resolve("bootstrap.log"), "[INFO] BUILD FAILURE\n");
        assertThat(cause(8)).as("no heap error").isEqualTo(Option.some("bootstrap"));

        ReportFixture.text(fx.out.resolve("bootstrap.log"), javacOome());

        assertThat(cause(8).or("")).startsWith("oom-jvm").endsWith("; bootstrap");
    }

    /// C-T-MEMBOOK am2: a mutate run below asked in which a mutant's JVM ran out of heap ends INCOMPLETE (15); the driver's marker, not the log, says so, because the log of a run at asked holds the same line under a RED that counts.
    @Test
    void aMutateExit15LeadsTheCauseWithOomJvmOnlyByTheDriversMarker() {
        var fx = mutateLog(javacOome());

        assertThat(cause(15)).as("the log alone").isEqualTo(Option.none());

        ReportFixture.text(fx.out.resolve("oom-jvm"), "m1\n");

        assertThat(cause(15).or("")).startsWith("oom-jvm");
        assertThat(cause(0)).as("exit 0 reads no marker").isEqualTo(Option.none());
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

    private static final String JVM_LINE = "java.lang.OutOfMemoryError: Java heap space";

    private String logOf(String... lines) {
        return String.join("\n", lines) + "\n";
    }

    /// MUST-NOT (ruling, pass-through): the real h5justctgcx9 excerpt (`PromiseContinueOnTest` prints `continueOn test: fatal`, the build then fails on a compile error in module storage, exit 6): no `oom-jvm`, the cause is as before.
    @Test
    void theRealH5justctgcx9ExcerptIsNotOomJvm() {
        buildLog(fixture("test-printed-oome-h5justctgcx9.log"));

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }

    /// MUST-NOT (ruling, pass-through): the real vnk22t9zxows excerpt, the same shape under another compile error (FAILED(rc), exit 6).
    @Test
    void theRealVnk22t9zxowsExcerptIsNotOomJvm() {
        buildLog(fixture("test-printed-oome-vnk22t9zxows.log"));

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }

    /// MUST-NOT (ruling, pass-through): temper's own `new OutOfMemoryError("Java heap space (test)")` printed by a test starts with the JVM's message and does not end with it.
    @Test
    void aJavaHeapSpaceTestLineIsNotOomJvm() {
        buildLog(logOf("[INFO] Running ArchiveFailingTwiceSealsLostTest", "java.lang.OutOfMemoryError: Java heap space (test)", "\tat org.pragmatica.temper.Test.run(Test.java:64)"));

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }

    /// SEAL (ruling): the real grg3iappstym excerpt: javac's in-process OOME plus Maven's own `[ERROR] Java heap space -> [Help 1]` after the summary.
    @Test
    void theRealGrg3iappstymExcerptLeadsTheCauseWithOomJvm() {
        buildLog(fixture("maven-oome-grg3iappstym.log"));

        assertThat(cause(6).or("")).startsWith("oom-jvm");
    }

    /// SEAL: Maven's own report line alone (no `java.lang.OutOfMemoryError` line) is the signal, whole line only.
    @Test
    void mavensOwnHeapSpaceReportAloneLeadsTheCauseWithOomJvm() {
        buildLog(logOf("[INFO] BUILD FAILURE", "[ERROR] Java heap space -> [Help 1]"));

        assertThat(cause(6).or("")).startsWith("oom-jvm");
    }

    /// MUST-NOT: Maven's report line with anything after it, or before it, is not the whole line.
    @Test
    void mavensHeapSpaceReportWithTextAroundItIsNotOomJvm() {
        buildLog(logOf("[ERROR] Java heap space -> [Help 1] and more", "x [ERROR] Java heap space -> [Help 1]"));

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }

    /// SEAL (ruling: the whole log, never the archive's 2 MiB tail): the OOME is more than 2 MiB before the log's end.
    @Test
    void anOomeMoreThanTwoMebibytesBeforeTheEndOfTheLogLeadsTheCauseWithOomJvm() {
        var padding = "[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.001 s -- in org.pragmatica.SomeTest\n";
        var log = new StringBuilder(JVM_LINE).append('\n');

        log.append(padding.repeat((3 << 20) / padding.length() + 1));
        log.append("[INFO] BUILD FAILURE\n");
        assertThat(log.length()).isGreaterThan((2 << 20) + 1);
        buildLog(log.toString());

        assertThat(cause(6).or("")).startsWith("oom-jvm");
    }

    /// SEAL: a log with Windows line ends (a trailing `\r` on the line) still matches.
    @Test
    void aLineEndingInCarriageReturnStillMatches() {
        buildLog("[INFO] x\r\n" + JVM_LINE + "\r\n[INFO] BUILD FAILURE\r\n");

        assertThat(cause(6).or("")).startsWith("oom-jvm");
    }

    /// SEAL: the last line needs no line end.
    @Test
    void aLastLineWithoutALineEndMatches() {
        buildLog("[INFO] x\n" + JVM_LINE);

        assertThat(cause(6).or("")).startsWith("oom-jvm");
    }

    /// SEAL: the other JVM messages of the ruling.
    @Test
    void theOtherJvmMessagesOfTheRulingMatch() {
        for (var message : new String[]{"GC overhead limit exceeded", "Metaspace", "Compressed class space", "Requested array size exceeds VM limit"}) {
            buildLog("Caused by: java.lang.OutOfMemoryError: " + message + "\n");
            assertThat(cause(6).or("")).as(message).startsWith("oom-jvm");
        }
    }

    /// MUST-NOT (ruling): `unable to create native thread` is no heap or metaspace limit.
    @Test
    void unableToCreateNativeThreadIsNotOomJvm() {
        buildLog(logOf("java.lang.OutOfMemoryError: unable to create native thread: possibly out of memory or process/resource limits reached"));

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }

    /// MUST-NOT: a line longer than the scan's limit is skipped whole, never matched on a part of it (a JVM message line is short).
    @Test
    void aLineLongerThanTheLimitIsSkipped() {
        buildLog("x".repeat(20_000) + JVM_LINE + "\n");

        assertThat(cause(6).or("")).doesNotContain("oom-jvm");
    }

    /// The cause keeps what the other readers said, after the leading `oom-jvm`: the exit-6 module list follows.
    @Test
    void theLeadingOomJvmKeepsTheReasonsThatFollow() {
        var fx = buildLog(javacOome());

        ReportFixture.text(fx.out.resolve("maven-reported-failure"), MODULES + "\n");

        assertThat(cause(6).or("")).startsWith("oom-jvm; ").endsWith("; " + MODULES);
    }

    /// FER pin (the absorbed failure of `ReportFindings.holdsJvmOome`): with no readable log the cause is what it was without the scan, the module list alone, never `oom-jvm` and never a failed read.
    @Test
    void anUnreadableLogLeavesTheCauseAsItWas() {
        var fx = new RunFindingsFixture(root).marked();

        ReportFixture.text(fx.out.resolve("maven-reported-failure"), MODULES + "\n");

        assertThat(cause(6)).isEqualTo(Option.some(MODULES));
        assertThat(cause(16)).isEqualTo(Option.none());
    }

    /// The scan reads every run of a `--repeat` build: the signal in the second run's log counts.
    @Test
    void theSignalInASecondRunLogCounts() {
        var fx = buildLog("[INFO] BUILD FAILURE\n");

        ReportFixture.text(fx.out.resolve("runs").resolve("2").resolve("mvn.log"), JVM_LINE + "\n");

        assertThat(cause(6).or("")).startsWith("oom-jvm");
    }
}

package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;

import static org.assertj.core.api.Assertions.assertThat;


/// #460, #438 (mutate leg), v456a NITs: the ONE agent-side reader of the Maven log, seen through its two consumers: the build leg (`findings`: what the summary quotes when the build failed before any test report, and `cause` for
/// exits 6 and 9) and the mutate leg (`cause` for exit 16, read from `mutate.log`). Labels only: no test here changes a verdict or an exit.
class MavenLogReaderTest {
    private static final String SERVED = "artifact unresolved: missing host seed OR the change names an artifact that does not exist";
    private static final String COORDINATE = "org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5";
    private static final String LEAD = "deps-unresolved; " + COORDINATE + "; " + SERVED;
    private static final String TRANSFER_COORDINATE = "org.testcontainers:testcontainers:jar:1.21.4";
    private static final String TRANSFER_LEAD = "deps-transfer; " + TRANSFER_COORDINATE + "; Premature end of Content-Length delimited message body; "
                                                + "a download failed in transit (a transport fault of the host's network or the repository, not the change)";
    private static final String MODULES = "Maven exited non-zero; FAILURE modules: app";

    /// The tail of ticket flc15dwh4jwm's log (pragmatica e91c46ed1a, `-pl aether/aether-deployment,aether/node -am test`), trimmed: the compiler's own block before the reactor summary, then the summary, then Maven's failure report.
    private static final String COMPILE_FAILURE = """
        [INFO] 94 warnings
        [ERROR] COMPILATION ERROR :
        [ERROR] /home/temper/.temper/ws/flc15dwh4jwm/aether/aether-deployment/src/main/java/NodeReplacementPlanner.java:[368,22] method revertOrKeep in class NodeReplacementPlanner cannot be applied to given types;
          required: NodeReplacementValue,Observation,java.lang.String
          reason: actual and formal argument lists differ in length
        [INFO] 1 error
        [INFO] Reactor Summary for Pragmatica 1.0.0-rc5:
        [INFO] Shared HTTP Authentication ......................... SUCCESS [  0.944 s]
        [INFO] Aether Deployment .................................. FAILURE [  3.1 s]
        [INFO] Aether Node ........................................ SKIPPED
        [INFO] BUILD FAILURE
        [INFO] Total time:  50.410 s (Wall Clock)
        [ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.14.0:compile (default-compile) on project aether-deployment: Compilation failure
        [ERROR] /home/temper/.temper/ws/flc15dwh4jwm/aether/aether-deployment/src/main/java/NodeReplacementPlanner.java:[368,22] method revertOrKeep in class NodeReplacementPlanner cannot be applied to given types;
        [ERROR]   required: NodeReplacementValue,Observation,java.lang.String
        [ERROR]   reason: actual and formal argument lists differ in length
        [ERROR] -> [Help 1]
        """;

    private static final String PLUGIN_LOG = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] core ............................................... SUCCESS [  1.2 s]
        [INFO] app ................................................ FAILURE [  0.5 s]
        [INFO] BUILD FAILURE
        [ERROR] Plugin org.pragmatica-lite:terra-maven-plugin:1.0.0-rc5 or one of its dependencies could not be resolved:
        [ERROR] Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central
        """;

    /// Ticket ulrm8tdklua2's line shape (testcontainers 1.21.4, Maven Central cut the body short; sealed `FAILED(rc)` with no infra cause before #538): the failed goal's line names the transfer.
    private static String transferLog(String reason) {
        return """
            [INFO] Reactor Summary for parent 1.0:
            [INFO] testing ............................................ FAILURE [  2.0 s]
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal on project testing: Could not resolve dependencies for project org.pragmatica-lite:testing:jar:1.0: Failed to collect dependencies at org.testcontainers:testcontainers:jar:1.21.4: Failed to read artifact descriptor for org.testcontainers:testcontainers:jar:1.21.4: Could not transfer artifact org.testcontainers:testcontainers:jar:1.21.4 from/to central (https://repo.maven.apache.org/maven2): %s -> [Help 1]
            """.formatted(reason);
    }

    private static final String SAME_WITHOUT = """
        [INFO] Reactor Summary for parent 1.0:
        [INFO] app ................................................ FAILURE [  0.5 s]
        [INFO] BUILD FAILURE
        """;

    /// Maven's own failed-goal line, printed before the summary (v456a row 4).
    private static final String BEFORE_THE_SUMMARY = """
        [ERROR] Failed to execute goal on project app: Could not resolve dependencies for project g:app:jar:1: Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central
        """ + SAME_WITHOUT;

    /// v456a row 1: a single-module build (no reactor summary) whose TEST printed the phrase.
    private static final String TEST_PRINTED = """
        Running p.SomeTest
        Could not find artifact org.pragmatica-lite:terra-maven-plugin:jar:1.0.0-rc5 in central
        [ERROR] Tests run: 1, Failures: 1
        [INFO] BUILD FAILURE
        [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.5.0:test (default-test) on project app: There are test failures.
        """;

    @TempDir
    Path root;

    private RunFindingsFixture fx() {
        var fx = new RunFindingsFixture(root).marked();

        ReportFixture.text(fx.workspace.resolve("pom.xml"), "<project/>");

        return fx;
    }

    private static RunFindingsFixture buildLog(RunFindingsFixture fx, int run, String log) {
        ReportFixture.text(fx.out.resolve("runs").resolve(String.valueOf(run)).resolve("mvn.log"), log);

        return fx;
    }

    private static Option<String> cause(RunFindingsFixture fx, Path root, int rc) {
        return ReportFindings.reportFindings(root.resolve("ws"), root.resolve("out"), _ -> {}).cause(RunFindingsFixture.ID, Option.none(), Exit.Exited.exited(rc));
    }

    @Test
    void aCompileFailureWithNoTestReportQuotesTheFailedGoalAndModuleThenTheFirstCompilerLine() {
        var fx = buildLog(fx(), 1, COMPILE_FAILURE);
        var summary = fx.findings().unwrap().summary();

        assertThat(summary.firstError()).startsWith("Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.14.0:compile (default-compile) on project aether-deployment: Compilation failure\n")
                                        .contains("NodeReplacementPlanner.java:[368,22] method revertOrKeep");
        assertThat(summary.modules()).extracting(ModuleCount::module).containsExactly("aether-deployment");
        assertThat(summary.failures()).isEmpty();
    }

    /// v463a: under `-fae` two modules fail and Maven prints one failed-goal line per module, in reactor order; the first is the one quoted, never the last.
    @Test
    void twoFailedModulesUnderFailAtEnd_quoteTheFirstFailedGoalAndModule() {
        var fx = buildLog(fx(), 1, """
            [INFO] Reactor Summary for parent 1.0:
            [INFO] core ............................................... FAILURE [  1.2 s]
            [INFO] app ................................................ FAILURE [  0.5 s]
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.14.0:compile (default-compile) on project core: Compilation failure
            [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.5.0:test (default-test) on project app: There are test failures.
            """);
        var summary = fx.findings().unwrap().summary();

        assertThat(summary.firstError()).startsWith("Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.14.0:compile (default-compile) on project core:");
        assertThat(summary.modules()).extracting(ModuleCount::module).containsExactly("core");
    }

    @Test
    void aFailingTestcaseKeepsItsOwnFirstError_theLogIsNotQuoted() {
        var fx = buildLog(fx(), 1, COMPILE_FAILURE);

        fx.fresh("m", "p.T", RunFindingsFixture.suite("p.T", ReportFixture.failure("p.T", "a", "boom")));

        var summary = fx.findings().unwrap().summary();

        assertThat(summary.firstError()).isEqualTo("boom");
        assertThat(summary.modules()).extracting(ModuleCount::module).containsExactly("m");
    }

    @Test
    void aLogWithNoFailedGoalQuotesNothing() {
        var summary = buildLog(fx(), 1, "[INFO] BUILD SUCCESS\n").findings().unwrap().summary();

        assertThat(summary.firstError()).isEmpty();
        assertThat(summary.modules()).isEmpty();
    }

    @Test
    void exit6ReadsTheResolutionFailureFromTheBuildLog_beforeTheModulesTheScriptNamed() {
        var fx = buildLog(fx(), 1, PLUGIN_LOG);

        ReportFixture.text(fx.out.resolve("maven-reported-failure"), MODULES + "\n");

        assertThat(cause(fx, root, 6)).isEqualTo(Option.some(LEAD + "; " + MODULES));
    }

    @Test
    void exit6WithNoFileStillReadsTheResolutionFailure_andExit9LeadsWithIt() {
        var fx = buildLog(fx(), 1, PLUGIN_LOG);

        assertThat(cause(fx, root, 6)).isEqualTo(Option.some(LEAD));
        ReportFixture.text(fx.out.resolve("maven-reported-failure"), "Maven reported BUILD FAILURE with exit 0\n");
        assertThat(cause(fx, root, 9)).isEqualTo(Option.some(LEAD + "; Maven reported BUILD FAILURE with exit 0"));
    }

    @Test
    void aPluginLineAloneNamesThePluginCoordinate() {
        var log = PLUGIN_LOG.lines().filter(line -> !line.contains("Could not find")).reduce("", (all, line) -> all + line + "\n");

        assertThat(cause(buildLog(fx(), 1, log), root, 6).or("")).startsWith("deps-unresolved; org.pragmatica-lite:terra-maven-plugin:1.0.0-rc5; ");
    }

    @Test
    void theSameLogWithoutTheLineCarriesNoDepsCause() {
        var fx = buildLog(fx(), 1, SAME_WITHOUT);

        ReportFixture.text(fx.out.resolve("maven-reported-failure"), MODULES + "\n");

        assertThat(cause(fx, root, 6)).isEqualTo(Option.some(MODULES));
    }

    @Test
    void aResolutionLineOfANestedBuildBeforeTheOuterSummaryIsNotTheCause() {
        var fx = buildLog(fx(), 1, "[ERROR] Could not find artifact nested:thing:jar:1 in central\n" + SAME_WITHOUT);

        assertThat(cause(fx, root, 6).or("")).doesNotContain("deps-unresolved");
    }

    @Test
    void mavensFailedGoalLinePrintedBeforeTheReactorSummaryIsTheCause() {
        assertThat(cause(buildLog(fx(), 1, BEFORE_THE_SUMMARY), root, 6).or("")).startsWith("deps-unresolved; " + COORDINATE + "; ");
    }

    @Test
    void aSingleModuleBuildWhoseTestPrintedThePhraseIsNotTheCause() {
        assertThat(cause(buildLog(fx(), 1, TEST_PRINTED), root, 6).or("")).doesNotContain("deps-unresolved");
    }

    @Test
    void aResolutionFailureInRun1IsReadWhenRun2WasGreen() {
        var fx = buildLog(buildLog(fx(), 1, PLUGIN_LOG), 2, "[INFO] BUILD SUCCESS\n");

        assertThat(cause(fx, root, 6)).isEqualTo(Option.some(LEAD));
    }

    @Test
    void exit16ReadsTheResolutionFailureFromTheMutateLog() {
        var fx = fx();

        ReportFixture.text(fx.out.resolve("mutate.log"), PLUGIN_LOG);

        assertThat(cause(fx, root, 16)).isEqualTo(Option.some(LEAD));
    }

    @Test
    void exit16WithNoResolutionLineHasNoCause() {
        var fx = fx();

        ReportFixture.text(fx.out.resolve("mutate.log"), SAME_WITHOUT);

        assertThat(cause(fx, root, 16)).isEqualTo(Option.none());
        assertThat(cause(fx(), root, 16)).as("no mutate.log").isEqualTo(Option.none());
    }

    @Test
    void noBuildLogMeansNothingQuotedAndNoDepsCause() {
        var fx = fx();

        assertThat(fx.findings().unwrap().summary().firstError()).isEmpty();
        assertThat(cause(fx, root, 6)).isEqualTo(Option.none());
        assertThat(cause(fx, root, 9).or("")).doesNotContain("deps-unresolved");
    }

    @Test
    void aTransferLineWithATransportSignatureLeadsWithDepsTransfer() {
        var fx = buildLog(fx(), 1, transferLog("Premature end of Content-Length delimited message body (expected: 2411012; received: 1048576)"));

        assertThat(cause(fx, root, 6)).isEqualTo(Option.some(TRANSFER_LEAD));
    }

    @Test
    void everyTransportSignatureReadsDepsTransfer() {
        for (var reason : new String[] {"Connection reset", "Read timed out", "Checksum validation failed, expected abc but is def"}) {
            assertThat(cause(buildLog(fx(), 1, transferLog(reason)), root, 6).or("")).as(reason).startsWith("deps-transfer; " + TRANSFER_COORDINATE + "; ");
        }
    }

    @Test
    void aTransferLineWithNoTransportSignatureIsNotDepsTransfer() {
        var fx = buildLog(fx(), 1, transferLog("status code: 403, reason phrase: Forbidden (403)"));

        assertThat(cause(fx, root, 6)).isEqualTo(Option.none());
    }

    /// #608: the shape of a build whose repository answered 429 while Maven read the POMs: no goal ran, no `BUILD FAILURE` line.
    @Test
    void aRepositoryThatRefusesForNowReadsDepsTransfer() {
        for (var status : new String[] {"429, reason phrase: Too Many Requests (429)", "500, reason phrase: Internal Server Error (500)", "502, reason phrase: Bad Gateway (502)", "503, reason phrase: Service Unavailable (503)", "504, reason phrase: Gateway Timeout (504)"}) {
            assertThat(cause(buildLog(fx(), 1, pomLog(status)), root, 6).or("")).as(status)
                      .startsWith("deps-transfer; io.netty:netty-bom:pom:4.2.22.Final; status code: " + status.substring(0, 3) + "; ");
        }
    }

    @Test
    void aRepositoryThatRefusesForGoodStaysDepsUnresolved() {
        for (var status : new String[] {"401, reason phrase: Unauthorized (401)", "403, reason phrase: Forbidden (403)", "404, reason phrase: Not Found (404)", "501, reason phrase: HTTPS Required (501)"}) {
            assertThat(cause(buildLog(fx(), 1, pomLog(status)), root, 6).or("")).as(status).startsWith("deps-unresolved; ");
        }
    }

    private static String pomLog(String status) {
        return """
            [ERROR] [ERROR] Some problems were encountered while processing the POMs:
            [ERROR] Unresolveable build extension: Plugin org.example:p:1.0 or one of its dependencies could not be resolved:
            [ERROR] Non-resolvable import POM: The following artifacts could not be resolved: io.netty:netty-bom:pom:4.2.22.Final (absent): Could not transfer artifact io.netty:netty-bom:pom:4.2.22.Final from/to central (https://repo.maven.apache.org/maven2): status code: %s @ line 587, column 25
            [ERROR] The build could not read 1 project -> [Help 1]
            """.formatted(status);
    }

    @Test
    void couldNotFindArtifactStaysDepsUnresolved() {
        var fx = buildLog(fx(), 1, PLUGIN_LOG);

        assertThat(cause(fx, root, 6)).isEqualTo(Option.some(LEAD));
    }

    @Test
    void aTransferFailureInThePluginResolutionLineIsDepsTransferNotUnresolved() {
        var log = transferLog("Connection reset").replace("Failed to execute goal on project testing: Could not resolve dependencies",
                                                            "Plugin org.example:p:1.0 or one of its dependencies could not be resolved");

        assertThat(cause(buildLog(fx(), 1, log), root, 6).or("")).startsWith("deps-transfer; ");
    }

    @Test
    void exit16ReadsATransferFailureFromTheMutateLog() {
        var fx = fx();

        ReportFixture.text(fx.out.resolve("mutate.log"), transferLog("Read timed out"));

        assertThat(cause(fx, root, 16).or("")).startsWith("deps-transfer; ");
    }
}

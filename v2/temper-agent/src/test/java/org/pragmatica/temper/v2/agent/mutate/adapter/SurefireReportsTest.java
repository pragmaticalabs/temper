package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// MU3: a build's own reports give its testcases per class and its failures, and are consumed, so the next build reads only its own.
class SurefireReportsTest {
    private static final String XML = "<testsuite><testcase classname=\"org.x.ATest\" name=\"ok\"/>"
                                      + "<testcase classname=\"org.x.ATest\" name=\"bad\"><failure message=\"m\"/></testcase></testsuite>";

    @TempDir
    Path workspace;

    @TempDir
    Path elsewhere;

    @Test
    void reportsAreCounted_failuresNamed_andConsumed() throws Exception {
        var dir = Files.createDirectories(workspace.resolve("mod/target/surefire-reports"));
        Files.writeString(dir.resolve("TEST-org.x.ATest.xml"), XML);
        var reports = SurefireReports.surefireReports(workspace);

        var run = reports.collect(1).unwrap();

        assertThat(run.testcasesByClass()).containsEntry("org.x.ATest", 2);
        assertThat(run.failures()).containsExactly("org.x.ATest#bad");
        assertThat(reports.collect(0).unwrap().testcasesByClass()).isEmpty();
    }

    @Test
    void aDoctypeIsRefused_notExpanded() throws Exception {
        var dir = Files.createDirectories(workspace.resolve("target/failsafe-reports"));
        Files.writeString(dir.resolve("TEST-x.xml"), "<!DOCTYPE a [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><testsuite/>");

        assertThat(SurefireReports.surefireReports(workspace).collect(0).isFailure()).isTrue();
    }

    @Test
    void clear_removesEveryLeftoverReport_andACollectAfterItSeesNone() throws Exception {
        var dir = Files.createDirectories(workspace.resolve("mod/target/surefire-reports"));
        Files.writeString(dir.resolve("TEST-org.x.ATest.xml"), XML);
        Files.writeString(dir.resolve("TEST-org.x.TornTest.xml"), "<testsuite><testcase");
        var reports = SurefireReports.surefireReports(workspace);

        assertThat(reports.clear().isSuccess()).isTrue();

        assertThat(dir.resolve("TEST-org.x.ATest.xml")).doesNotExist();
        assertThat(dir.resolve("TEST-org.x.TornTest.xml")).doesNotExist();
        assertThat(reports.collect(0).unwrap().testcasesByClass()).isEmpty();
    }

    @Test
    void aTornReport_failsTheCollectOfTheBuildThatWroteIt() throws Exception {
        var dir = Files.createDirectories(workspace.resolve("target/surefire-reports"));
        Files.writeString(dir.resolve("TEST-org.x.TornTest.xml"), "<testsuite><testcase");

        assertThat(SurefireReports.surefireReports(workspace).collect(1).isFailure()).isTrue();
    }

    @Test
    void aReportFileOutsideATargetReportDirectory_isNeitherReadNorRemoved() throws Exception {
        var fixture = Files.createDirectories(workspace.resolve("src/test/resources/surefire-reports"));
        Files.writeString(fixture.resolve("TEST-org.x.ATest.xml"), XML);
        var reports = SurefireReports.surefireReports(workspace);

        assertThat(reports.clear().isSuccess()).isTrue();
        assertThat(reports.collect(0).unwrap().testcasesByClass()).isEmpty();
        assertThat(fixture.resolve("TEST-org.x.ATest.xml")).exists();
    }

    @Test
    void aSymlinkNamedLikeAReport_isNeitherReadNorFollowed() throws Exception {
        var dir = Files.createDirectories(workspace.resolve("target/surefire-reports"));
        var outside = Files.writeString(elsewhere.resolve("outside.xml"), XML);

        Files.createSymbolicLink(dir.resolve("TEST-org.x.LinkTest.xml"), outside);

        assertThat(SurefireReports.surefireReports(workspace).collect(0).unwrap().testcasesByClass()).isEmpty();
        assertThat(outside).exists();
    }
}

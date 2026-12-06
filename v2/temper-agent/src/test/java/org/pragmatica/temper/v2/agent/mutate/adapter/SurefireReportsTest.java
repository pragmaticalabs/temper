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
}

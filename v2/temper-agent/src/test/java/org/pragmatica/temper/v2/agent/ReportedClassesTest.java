package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ReportedClasses;

import static org.pragmatica.temper.v2.agent.ReportFixture.EVERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.ReportedClass.reportedClass;

/// The reported list ReportedSet reads: one entry per report file under a plugin's reports directory, its file name and the
/// number of its testcases (the `classname` attribute is not read: a report is identified by its file); a report with no testcase is listed with none (G3).
class ReportedClassesTest {
    @TempDir
    Path root;

    @Test
    void everyReportFileIsListedWithItsTestcaseCount() {
        ReportFixture.report(root, "m", "surefire", "p.ATest", 2, ReportFixture.ok("p.ATest", "a"), ReportFixture.ok("p.ATest", "b"));
        ReportFixture.report(root, "m", "failsafe", "p.AIT", 1, ReportFixture.ok("p.AIT", "c"));
        ReportFixture.report(root, "m", "surefire", "p.ATest$Inner", 1, ReportFixture.ok("p.ATest$Inner", "d"));

        var listed = ReportedClasses.read(root, EVERY).unwrap();

        assertThat(listed).containsExactlyInAnyOrder(reportedClass("TEST-p.ATest.xml", 2).unwrap(),
                                                     reportedClass("TEST-p.AIT.xml", 1).unwrap(),
                                                     reportedClass("TEST-p.ATest$Inner.xml", 1).unwrap());
    }

    @Test
    void aReportWithNoTestcaseIsListedWithNone() {
        ReportFixture.report(root, "m", "surefire", "p.BTest", 0);

        assertThat(ReportedClasses.read(root, EVERY).unwrap()).containsExactly(reportedClass("TEST-p.BTest.xml", 0).unwrap());
    }

    @Test
    void aReportFileOutsideAReportsDirectoryIsNotListed() {
        ReportFixture.text(root.resolve("m/target/other/TEST-p.CTest.xml"), "<testsuite/>");

        assertThat(ReportedClasses.read(root, EVERY).unwrap()).isEmpty();
    }

    @Test
    void anUnreadableReportIsAFailureNotAnEmptyList() {
        ReportFixture.text(root.resolve("m/target/surefire-reports/TEST-p.DTest.xml"), "<testsuite><testcase");

        assertThat(ReportedClasses.read(root, EVERY).isFailure()).isTrue();
    }

    @Test
    void aReportFileWithNoClassNameIsRefusedNotSkipped() {
        ReportFixture.text(root.resolve("m/target/surefire-reports/TEST-.xml"), "<testsuite/>");

        String outcome = ReportedClasses.read(root, EVERY)
                                        .fold(cause -> cause.message(), _ -> "read succeeded");

        assertThat(outcome).contains("TEST-.xml");
    }
}

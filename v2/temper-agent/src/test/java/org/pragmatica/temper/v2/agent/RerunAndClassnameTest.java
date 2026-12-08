package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.RunFindingsFixture.suite;

/// C-V213-R1 item 2: a testcase is read as v1's `ReportScan` reads it. The first of `<failure>`, `<error>`, `<skipped>` decides; with none of them a
/// `<rerunFailure>` or `<rerunError>` makes it failed (a test that failed on every rerun and left no `<failure>`), a `<flakyFailure>` does not (it
/// passed in the end); a testcase with no `classname` takes the name of its enclosing `<testsuite>`, so no test id is ever `#name`.
class RerunAndClassnameTest {
    @TempDir
    Path root;

    private RunFindingsFixture run(String xml) {
        var run = new RunFindingsFixture(root).marked();

        run.fresh("m", "p.T", xml);

        return run;
    }

    @Test
    void aRerunFailureWithNoFailureIsAFailedTestcase() {
        var findings = run(suite("p.T", "<testcase name=\"a\" classname=\"p.T\"><rerunFailure message=\"m\" type=\"t\">trace</rerunFailure></testcase>")).findings().unwrap();

        assertThat(findings.counts().failed()).isEqualTo(1);
        assertThat(findings.summary().failures()).containsExactly("p.T#a");
    }

    @Test
    void aRerunErrorWithNoFailureIsAFailedTestcase() {
        var findings = run(suite("p.T", "<testcase name=\"a\" classname=\"p.T\"><rerunError message=\"m\" type=\"t\">trace</rerunError></testcase>")).findings().unwrap();

        assertThat(findings.counts().failed()).isEqualTo(1);
        assertThat(findings.summary().failures()).containsExactly("p.T#a");
    }

    @Test
    void aRerunOnlyFailureKeepsItsDetailRow() {
        var findings = run(suite("p.T", "<testcase name=\"a\" classname=\"p.T\"><rerunFailure message=\"rerun boom\" type=\"t\">trace</rerunFailure></testcase>")).findings().unwrap();

        assertThat(findings.summary().failureDetails()).extracting(detail -> detail.className() + "#" + detail.method() + ": " + detail.message())
                                                       .as("C-V279-R4 B2: a rerun-only failure's detail row carries class, method and message")
                                                       .containsExactly("p.T#a: rerun boom");
    }

    @Test
    void aFlakyTestThatPassedOnARerunIsNotFailed() {
        var findings = run(suite("p.T", "<testcase name=\"a\" classname=\"p.T\"><flakyFailure message=\"m\" type=\"t\">trace</flakyFailure></testcase>")).findings().unwrap();

        assertThat(findings.counts().testcases()).isEqualTo(1);
        assertThat(findings.counts().failed()).isZero();
        assertThat(findings.summary().failures()).isEmpty();
    }

    @Test
    void aTestThatFailsOnEveryRerunIsOneFailure() {
        var findings = run(suite("p.T",
                                 "<testcase name=\"a\" classname=\"p.T\"><failure message=\"m\" type=\"t\">first</failure>"
                                 + "<rerunFailure message=\"m\" type=\"t\">second</rerunFailure><rerunFailure message=\"m\" type=\"t\">third</rerunFailure></testcase>")).findings().unwrap();

        assertThat(findings.counts().failed()).isEqualTo(1);
        assertThat(findings.summary().failures()).containsExactly("p.T#a");
        assertThat(findings.summary().firstError()).isEqualTo("first");
    }

    @Test
    void aTestcaseWithNoClassnameIsNamedByItsSuite() {
        var findings = run(suite("p.Suite", "<testcase name=\"x\"><failure message=\"m\" type=\"t\">boom</failure></testcase>")).findings().unwrap();

        assertThat(findings.summary().failures()).containsExactly("p.Suite#x");
    }
}

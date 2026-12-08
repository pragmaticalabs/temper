package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;
import org.pragmatica.temper.v2.agent.mutate.TestId;

import static org.pragmatica.temper.v2.agent.ReportFixture.EVERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.ReportFixture.failure;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.ReportFixture.report;

/// I14: the record's summary built from reports: the first 50 failures, the first error cut on a line boundary at 4 KiB.
class SummaryFromReportsTest {
    @Test
    void fiftyOneFailuresAreCutToTheFirstFiftyInReportOrder(@TempDir Path workspace) {
        var cases = IntStream.range(0, 51).mapToObj(i -> failure("p.A", String.format("t%02d()", i), "boom " + i)).toArray(String[]::new);

        report(workspace, "m", "surefire", "A", 51, cases);
        var summary = ReportCounter.tally(workspace, EVERY).unwrap().summary();

        assertThat(summary.failures()).hasSize(50);
        assertThat(summary.failures().getFirst()).isEqualTo("p.A#t00()");
        assertThat(summary.failures().getLast()).isEqualTo("p.A#t49()");
        assertThat(ReportCounter.tally(workspace, EVERY).unwrap().counts().failed()).isEqualTo(51);
    }

    @Test
    void theFirstErrorIsTheFirstFailuresTextCutOnALineBoundary(@TempDir Path workspace) {
        var line = "\tat p.Deep.frame(Deep.java:1) padding padding padding padding padding padding\n";
        var trace = "java.lang.AssertionError: first\n" + line.repeat(100);

        report(workspace, "m", "surefire", "A", 2, ok("p.A", "fine()"), failure("p.A", "bad()", trace), failure("p.A", "later()", "second"));
        var error = ReportCounter.tally(workspace, EVERY).unwrap().summary().firstError();

        assertThat(trace.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(4096);
        assertThat(error.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4096);
        assertThat(error).startsWith("java.lang.AssertionError: first\n").endsWith("\n").isEqualTo(trace.substring(0, error.length()));
        assertThat(error).doesNotContain("second");
    }

    @Test
    void aFailureWithNoTextFallsBackToItsMessageAttribute(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "A", 1, failure("p.A", "bad()", ""));
        assertThat(ReportCounter.tally(workspace, EVERY).unwrap().summary().firstError()).isEqualTo("m");
    }

    @Test
    void aFailureWithABlankMessageAttributeIsDetailedByTheFirstLineOfItsText(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "A", 1,
               "<testcase name=\"bad()\" classname=\"p.A\"><failure message=\" \" type=\"t\">java.lang.AssertionError: first\n\tat p.A.bad(A.java:1)\n</failure></testcase>");
        var details = ReportCounter.tally(workspace, EVERY).unwrap().summary().failureDetails();

        assertThat(details).extracting(detail -> detail.message()).as("C-V279-R4 B1: blank message attribute -> first line of the failure text")
                           .containsExactly("java.lang.AssertionError: first");
    }

    @Test
    void aFailureWithNoMessageAttributeIsDetailedByTheFirstLineOfItsText(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "A", 1,
               "<testcase name=\"bad()\" classname=\"p.A\"><error type=\"t\">java.lang.IllegalStateException: boom\n\tat p.A.bad(A.java:1)\n</error></testcase>");
        var details = ReportCounter.tally(workspace, EVERY).unwrap().summary().failureDetails();

        assertThat(details).extracting(detail -> detail.message()).as("C-V279-R4 B1: absent message attribute -> first line of the failure text")
                           .containsExactly("java.lang.IllegalStateException: boom");
    }

    @Test
    void noFailuresIsAnEmptySummary(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "A", 1, ok("p.A", "a()"));
        var summary = ReportCounter.tally(workspace, EVERY).unwrap().summary();

        assertThat(summary.failures()).isEmpty();
        assertThat(summary.firstError()).isEmpty();
    }

    @Test
    void theTalliedFailuresAreNamedThroughTestIdAsTheReportSpellsThem(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "A", 2, ok("p.A", "fine()"), failure("p.A$Nested", "bad(int)[2]", "boom"));

        assertThat(ReportCounter.tally(workspace, EVERY).unwrap().failures())
                .containsExactly(TestId.testId("p.A$Nested", Option.some("bad(int)[2]")));
    }

    @Test
    void moreModuleRowsThanTheCapAreCutAndTheSummarySaysHowMany(@TempDir Path workspace) {
        IntStream.range(0, 502).forEach(i -> report(workspace, String.format("m%03d", i), "surefire", "A", 1, ok("p.A", "a()")));
        var summary = ReportCounter.tally(workspace, EVERY).unwrap().summary();

        assertThat(summary.modules()).hasSize(500);
        assertThat(summary.rowsTruncated()).as("rows_truncated").isEqualTo(2);
    }

    @Test
    void failuresBeyondTheDetailsAreCountedAsNotShownAndTheTotalIsExact(@TempDir Path workspace) {
        var cases = IntStream.range(0, 53).mapToObj(i -> failure("p.A", String.format("t%02d()", i), "boom " + i)).toArray(String[]::new);

        report(workspace, "m", "surefire", "A", 53, cases);
        var summary = ReportCounter.tally(workspace, EVERY).unwrap().summary();

        assertThat(summary.failureDetails()).hasSize(50);
        assertThat(summary.failuresTotal()).as("failures_total").isEqualTo(53);
        assertThat(summary.failuresNotShown()).as("failures_not_shown: failing tests with no detail in the record").isEqualTo(3);
    }

    @Test
    void anElementCountNotTheTestsAttributeIsTheRow(@TempDir Path workspace) {
        report(workspace, "m-nested", "surefire", "N", 0, ok("p.N", "a()"), ok("p.N", "b()"), ok("p.N", "c()"));
        report(workspace, "m-over", "surefire", "O", 5, ok("p.O", "a()"), ok("p.O", "b()"));
        var rows = ReportCounter.tally(workspace, EVERY).unwrap().modules();

        assertThat(rows).extracting(row -> row.module() + ":" + row.testcases()).containsExactly("m-nested:3", "m-over:2");
    }
}

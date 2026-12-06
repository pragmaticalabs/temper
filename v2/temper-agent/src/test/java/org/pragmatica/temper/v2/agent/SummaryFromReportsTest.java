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
}

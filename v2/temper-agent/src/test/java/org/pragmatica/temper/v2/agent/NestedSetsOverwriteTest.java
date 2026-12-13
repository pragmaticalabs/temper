package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.ReportFixture.EVERY;
import static org.pragmatica.temper.v2.agent.ReportFixture.failure;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.ReportFixture.report;

/// #342, invariant: one testcase is counted exactly once, whatever the report file layout. Surefire writes the test sets of an `@Nested` class into the OUTER's `TEST-<Outer>.xml`
/// (the suite attribute `tests="0"`), and a run that executes the sets more than once (tc-mech4: forkCount 6 plus a second execution) leaves the same testcase several times in that one
/// file: `SelectionsTest` held 38 elements for its 23 tests. The fixture is that shape.
class NestedSetsOverwriteTest {
    private static final String OUTER = "p.SelectionsTest";

    @Test
    void aTestcaseRepeatedInTheOuterReportIsCountedOnce(@TempDir Path workspace) {
        report(workspace, "m", "surefire", OUTER, 0, twice(ok(OUTER + "$Skip", "a()"), ok(OUTER + "$Skip", "b()"), ok(OUTER + "$Reached", "c()")));
        var counts = ReportCounter.tally(workspace, EVERY).unwrap().counts();

        assertThat(counts.surefire().testcases()).isEqualTo(3);
    }

    @Test
    void aFailingTestcaseRepeatedInTheOuterReportFailsOnce(@TempDir Path workspace) {
        report(workspace, "m", "surefire", OUTER, 0, twice(failure(OUTER + "$Skip", "a()", "boom"), ok(OUTER + "$Skip", "b()")));
        var tally = ReportCounter.tally(workspace, EVERY).unwrap();

        assertThat(tally.counts().surefire().testcases()).isEqualTo(2);
        assertThat(tally.counts().surefire().failed()).isEqualTo(1);
        assertThat(tally.failures()).hasSize(1);
    }

    @Test
    void theSameMethodNameInTwoNestedClassesIsTwoTestcases(@TempDir Path workspace) {
        report(workspace, "m", "surefire", OUTER, 0, ok(OUTER + "$Skip", "a()"), ok(OUTER + "$Reached", "a()"));

        assertThat(ReportCounter.tally(workspace, EVERY).unwrap().counts().surefire().testcases()).isEqualTo(2);
    }

    private static String[] twice(String... cases) {
        return Stream.concat(Stream.of(cases), Stream.of(cases)).toArray(String[]::new);
    }
}

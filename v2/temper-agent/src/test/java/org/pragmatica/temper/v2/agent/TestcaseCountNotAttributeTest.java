package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ReportCounter;

import static org.pragmatica.temper.v2.agent.ReportFixture.EVERY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.ReportFixture.error;
import static org.pragmatica.temper.v2.agent.ReportFixture.failure;
import static org.pragmatica.temper.v2.agent.ReportFixture.ok;
import static org.pragmatica.temper.v2.agent.ReportFixture.report;
import static org.pragmatica.temper.v2.agent.ReportFixture.skipped;

/// I2 (VR2): counts are `<testcase>` elements per plugin, never the `tests=` attribute. The fixtures' `tests=` disagrees with
/// their elements, and one report holds an `@Nested` class's testcases.
class TestcaseCountNotAttributeTest {
    @Test
    void theElementsAreCountedNotTheAttributeNestedClassesIncluded(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "p.Outer", 7, ok("p.Outer", "a()"), ok("p.Outer$Inner", "b()"), ok("p.Outer$Inner", "c()"));
        var counts = ReportCounter.tally(workspace, EVERY).unwrap().counts();

        assertThat(counts.surefire().testcases()).isEqualTo(3);
        assertThat(counts.surefire().failed()).isZero();
    }

    @Test
    void surefireAndFailsafeAreCountedApartAndFailuresErrorsAreFailed(@TempDir Path workspace) {
        report(workspace, "m", "surefire", "A", 99, ok("p.A", "a()"), failure("p.A", "b()", "boom"), skipped("p.A", "c()"));
        report(workspace, "m2", "failsafe", "B", 0, error("p.B", "a()", "bang"), ok("p.B", "b()"));
        var counts = ReportCounter.tally(workspace, EVERY).unwrap().counts();

        assertThat(counts.surefire().testcases()).isEqualTo(3);
        assertThat(counts.surefire().failed()).isEqualTo(1);
        assertThat(counts.failsafe().testcases()).isEqualTo(2);
        assertThat(counts.failsafe().failed()).isEqualTo(1);
    }

    @Test
    void reportsOutsideATargetReportsDirectoryAreNotCounted(@TempDir Path workspace) {
        ReportFixture.write(workspace.resolve("src/test/resources/TEST-fixture.xml"), 1, ok("p.F", "a()"));
        ReportFixture.write(workspace.resolve("m/target/other-reports/TEST-x.xml"), 1, ok("p.F", "a()"));
        ReportFixture.write(workspace.resolve("m/target/surefire-reports/notes.xml"), 1, ok("p.F", "a()"));
        assertThat(ReportCounter.tally(workspace, EVERY).unwrap().counts().testcases()).isZero();
    }

    @Test
    void noReportsAtAllIsZeroNotAnError(@TempDir Path workspace) {
        var tally = ReportCounter.tally(workspace, EVERY).unwrap();

        assertThat(tally.counts().testcases()).isZero();
        assertThat(tally.failures()).isEmpty();
    }
}

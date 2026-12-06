package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V209-ACCEPT L1 applied to the real classes: in the tally (`agent.report`) and mutate (`agent.mutate`) packages no class but
/// `TestId` spells a test id (see `TestIdSpelling`). Failure inputs: `TestIdSpellingTest`.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2.agent", importOptions = ImportOption.DoNotIncludeTests.class)
class TestIdSpellingArchTest {
    @ArchTest
    static void noTallyOrMutateClassButTestIdSpellsATestId(JavaClasses classes) {
        assertThat(TestIdSpelling.violations(classes, TestIdSpelling::inTallyOrMutate)).as("classes that spell a test id themselves").isEmpty();
    }

    /// Instrument check: the rule looks at TestId, at the tally's scan and at the mutate adapter that once spelled ids. A classpath
    /// that lost them would make the rule above vacuously green.
    @ArchTest
    static void theAnalysedSet_holdsTestIdAndTheClassesThatReadReports(JavaClasses classes) {
        assertThat(classes.contain(TestIdSpelling.TEST_ID)).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.agent.report.ReportScan")).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.agent.mutate.adapter.SurefireReports")).isTrue();
    }
}

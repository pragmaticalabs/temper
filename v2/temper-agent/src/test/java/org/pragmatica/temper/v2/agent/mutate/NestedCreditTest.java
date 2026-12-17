package org.pragmatica.temper.v2.agent.mutate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.mutate.Bound.Reading;
import org.pragmatica.temper.v2.agent.mutate.adapter.SurefireReports;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;

import static org.assertj.core.api.Assertions.assertThat;

/// #457: the control of a mutate job whose expected class is a JUnit 5 container whose testcases all sit in `@Nested` classes. The report is the
/// real one surefire 3.0.2 wrote for `NestedSurefireShapeTest` (`src/test/resources/surefire/TEST-nested-container.xml`): suite
/// `org.pragmatica.temper.v2.agent.mutate.NestedSurefireShapeTest` with `tests="0"`, testcases with `classname` `...NestedSurefireShapeTest$First` and `...$Second`.
class NestedCreditTest {
    private static final String OUTER = "org.pragmatica.temper.v2.agent.mutate.NestedSurefireShapeTest";

    private static final BuildLog NO_LOG = () -> BuildLog.LogErrors.logErrors(Option.none(), Option.none());

    @TempDir
    Path workspace;

    private OwnRun reportedRun() throws IOException {
        var dir = Files.createDirectories(workspace.resolve("integrations/m/target/surefire-reports"));

        try (var report = getClass().getResourceAsStream("/surefire/TEST-nested-container.xml")) {
            Files.write(dir.resolve("TEST-" + OUTER + ".xml"), report.readAllBytes());
        }

        return SurefireReports.surefireReports(workspace).collect(0).unwrap();
    }

    @Test
    void theNestedTestcasesAreKeyedUnderTheirOwnBinaryClassNames() throws IOException {
        assertThat(reportedRun().testcasesByClass()).containsOnlyKeys(OUTER + "$First", OUTER + "$Second");
    }

    @Test
    void aSimpleOuterNameCreditsTheControl() throws IOException {
        assertThat(Control.of(reportedRun(), List.of("NestedSurefireShapeTest"), NO_LOG)).isEqualTo(Control.GREEN);
    }

    @Test
    void aQualifiedOuterNameCreditsTheControl() throws IOException {
        assertThat(Control.of(reportedRun(), List.of(OUTER), NO_LOG)).isEqualTo(Control.GREEN);
    }

    @Test
    void aMethodEntryNamingTheNestedClassCreditsTheControl() throws IOException {
        assertThat(Control.of(reportedRun(), List.of("NestedSurefireShapeTest$First#passes"), NO_LOG)).isEqualTo(Control.GREEN);
    }

    @Test
    void aMethodEntryNamingTheOuterClassCreditsTheControlWhenTheMethodIsInANestedOne() throws IOException {
        assertThat(Control.of(reportedRun(), List.of("NestedSurefireShapeTest#passes"), NO_LOG)).isEqualTo(Control.GREEN);
    }

    @Test
    void aMutantWhoseMethodEntryNamesTheOuterClassIsRedByAFailureInANestedOne() throws IOException {
        var ran = reportedRun().testcasesByClass();
        var failed = OwnRun.ownRun(1, ran, List.of(OUTER + "$First#passes"), false);

        assertThat(MutantOutcomes.classify(failed, List.of("NestedSurefireShapeTest#passes"), false, Reading.WITHIN))
                .isEqualTo(MutantOutcome.RED);
    }

    @Test
    void aMethodEntryOfAnotherClassWhoseNameEndsTheSameCreditsNothing() throws IOException {
        assertThat(Control.of(reportedRun(), List.of("OtherNestedSurefireShapeTest#passes"), NO_LOG)).isInstanceOf(Control.Uncredited.class);
    }
}

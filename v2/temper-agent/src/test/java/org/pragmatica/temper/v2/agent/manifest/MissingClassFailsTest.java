package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.ManifestEntry.manifestEntry;
import static org.pragmatica.temper.v2.agent.manifest.ManifestResults.manifestResult;
import static org.pragmatica.temper.v2.agent.manifest.ReportedClass.reportedClass;

/// I3 (S33, FI13): a run asked for A and B whose rc is 0 and whose tests did not fail still fails when B was never reported.
/// VerdictRules rule 8 reads only `ManifestResult.missing()` (`FAILED(missing-classes)` when it is not empty), so the
/// test pins what the manifest hands it. The whole record goes through the verdict with the writer (G12).
class MissingClassFailsTest {
    private static final Set<ManifestEntry> ASKED = Set.of(manifestEntry("m", "p.A", Runner.SUREFIRE), manifestEntry("m", "p.B", Runner.SUREFIRE));

    @Test
    void aClassThatWasAskedForAndHasNoReportIsMissing() {
        var result = manifestResult(ASKED, List.of(reportedClass("TEST-p.A.xml", 2).unwrap()));

        assertThat(result.missing()).containsExactly("p.B");
        assertThat(result.hasExpected()).isTrue();
    }

    /// TRIPWIRE (CTO ruling 2026-12-13, #342): FI13 ("a class whose report holds no testcase is missing") is SUSPENDED while surefire
    /// can leave an @Nested class's outer file with only its empty set. This pins today's behaviour; when the overwrite is fixed at source,
    /// this test is meant to flip: restore FI13 then (assert `containsExactly("p.B")`).
    @Test
    void tripwire_aClassWhoseReportHoldsNoTestcaseIsPresentWhileFI13IsSuspended() {
        var result = manifestResult(ASKED, List.of(reportedClass("TEST-p.A.xml", 2).unwrap(), reportedClass("TEST-p.B.xml", 0).unwrap()));

        assertThat(result.missing())
                .as("FI13 is suspended (#342): a 0-testcase report counts as present. If the report overwrite is fixed at source, restore FI13: p.B must be missing")
                .isEmpty();
    }

    @Test
    void everyClassReportedMeansNothingIsMissing() {
        var result = manifestResult(ASKED, List.of(reportedClass("TEST-p.A.xml", 2).unwrap(), reportedClass("TEST-p.B.xml", 1).unwrap()));

        assertThat(result.missing()).isEmpty();
        assertThat(result.drift()).isEmpty();
    }
}

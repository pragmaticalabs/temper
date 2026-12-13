package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.ManifestEntry.manifestEntry;
import static org.pragmatica.temper.v2.agent.manifest.ManifestResults.manifestResult;

/// CTO ruling 2026-12-13 (smoke yuea1lzzlxu9: 124 expected, 67 reported, 57 "missing"): the manifest's unit of identity is the
/// top-level test class on the reported side too. Surefire files every case of a nested class under the outer class's
/// `TEST-<name>.xml`, and under 3.5.4 - 3.5.6 the `classname` of a case may be a `@DisplayName` text; neither names a class.
class TopLevelIdentityTest {
    private static Set<ManifestEntry> asked(String... classes) {
        return Set.of(classes).stream().map(name -> manifestEntry("m", name, Runner.SUREFIRE)).collect(Collectors.toSet());
    }

    /// The `classname` a case carries is never read, so the helper only keeps the shape of the smoke's reports readable.
    private static ReportedClass report(String file, String classname, int testcases) {
        return ReportedClass.reportedClass(file, testcases).unwrap();
    }

    @Test
    void aReportCarryingTwoLevelsOfNestedCasesIsTheTopLevelClass() {
        var result = manifestResult(asked("p.Outer"), List.of(report("TEST-p.Outer.xml", "p.Outer$A$B", 3)));

        assertThat(result.missing()).isEmpty();
        assertThat(result.drift()).isEmpty();
    }

    @Test
    void aReportWhoseClassnameIsADisplayTextIsTheTopLevelClassOfItsFile() {
        var result = manifestResult(asked("p.VerifyTest", "p.Other"),
                                    List.of(report("TEST-p.VerifyTest.xml", "Verify class tests", 40),
                                            report("TEST-p.Other.xml", "Verify.Is class tests", 2)));

        assertThat(result.missing()).isEmpty();
        assertThat(result.drift()).isEmpty();
    }

    @Test
    void aClassWhoseOnlyTestsAreNestedIsReportedByItsFile() {
        var result = manifestResult(asked("p.Only"), List.of(report("TEST-p.Only.xml", "p.Only$Inner", 1)));

        assertThat(result.missing()).isEmpty();
        assertThat(result.drift()).isEmpty();
    }

    @Test
    void aTopLevelClassWithNoReportIsStillMissing_whateverItsNestedSiblingsReported() {
        var result = manifestResult(asked("p.Outer", "p.Truncated"),
                                    List.of(report("TEST-p.Outer.xml", "p.Outer$A$B", 3)));

        assertThat(result.missing()).containsExactly("p.Truncated");
    }

    /// A static member class run by its own path is filed under its own report, which the expected side names too.
    @Test
    void aStaticMemberClassFileWhoseClassnameIsADisplayTextIsItsOwnIdentity() {
        var result = manifestResult(asked("p.Outer$Static"), List.of(report("TEST-p.Outer$Static.xml", "Shown", 1)));

        assertThat(result.missing()).isEmpty();
        assertThat(result.drift()).isEmpty();
    }

    /// A `$` is a legal character of a top-level class's own name: no identity is cut at it.
    @Test
    void aTopLevelClassWhoseNameContainsADollarIsReportedByItsOwnFile() {
        var result = manifestResult(asked("p.Outer$Odd", "p.Outer"),
                                    List.of(report("TEST-p.Outer$Odd.xml", "p.Outer$Odd", 1)));

        assertThat(result.missing()).containsExactly("p.Outer");
        assertThat(result.drift()).isEmpty();
    }

    @Test
    void aReportFileNotNamedTestNameXmlIsRefused_neverSkipped() {
        for (var file : List.of("surefire.xml", "TEST-.xml", "TEST-p.A.txt", "p.A.xml", "")) {
            assertThat(ReportedClass.reportedClass(file, 1).isFailure()).as(file).isTrue();
        }
        assertThat(ReportedClass.reportedClass("TEST-p.A.xml", 1).unwrap().identity()).isEqualTo("p.A");
    }
}

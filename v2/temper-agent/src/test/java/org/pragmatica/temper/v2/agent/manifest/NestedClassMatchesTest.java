package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.ReportedClass.reportedClass;

/// I4 (S34, VR3, #128; CTO ruling 2026-12-13): a report is identified by its file `TEST-<name>.xml` read through
/// [ReportIdentity#topLevel(String)], so the file of a nested class (`TEST-p.Outer$Inner.xml`) and the file of its outer class are the
/// same identity, `p.Outer`; a class of another outer class is not.
class NestedClassMatchesTest {
    @Test
    void theOuterClassFileIsTheOuterClass() {
        assertThat(ReportedSet.reported(List.of(reportedClass("TEST-p.Outer.xml", 3)))).containsExactly("p.Outer");
    }

    @Test
    void theFileOfANestedClassIsItsOuterClass() {
        assertThat(ReportedSet.reported(List.of(reportedClass("TEST-p.Outer$Inner.xml", 1)))).containsExactly("p.Outer");
        assertThat(ReportedSet.reported(List.of(reportedClass("TEST-p.Outer$Inner$Deep.xml", 1)))).containsExactly("p.Outer");
    }

    @Test
    void aNestedClassOfAnotherOuterClassIsAnotherIdentity() {
        assertThat(ReportedSet.reported(List.of(reportedClass("TEST-p.Other$Inner.xml", 1)))).isEqualTo(Set.of("p.Other"));
    }

    @Test
    void aReportWithNoTestcaseReportsNothing() {
        assertThat(ReportedSet.reported(List.of(reportedClass("TEST-p.Outer$Inner.xml", 0)))).isEmpty();
    }

    @Test
    void aFileNotNamedAsAReportKeepsItsOwnNameSoNoExpectationClaimsIt() {
        assertThat(ReportedSet.reported(List.of(reportedClass("whatever.xml", 1)))).containsExactly("whatever.xml");
    }

    @Test
    void theTopLevelOfAnyBinaryNameIsTheNameBeforeTheFirstDollar() {
        assertThat(ReportIdentity.topLevel("p.Outer")).isEqualTo("p.Outer");
        assertThat(ReportIdentity.topLevel("p.Outer$A$B")).isEqualTo("p.Outer");
    }
}

package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.manifest.ReportedClass.reportedClass;

/// I4 (S34, VR3, #128): an expectation of `p.Outer$Inner` is satisfied by a report named `p.Outer$Inner`, by one named `p.Outer`
/// (surefire reports a nested class under its outer class) and by the file `TEST-p.Outer$Inner.xml`; `p.Other$Inner` does
/// not satisfy it. The nested names `p.Outer$*` also satisfy an expectation of `p.Outer`.
class NestedClassMatchesTest {
    private static final Set<String> EXPECTED = Set.of("p.Outer$Inner");

    private static Set<String> missingWith(ReportedClass observed) {
        return ReportedSet.reported(EXPECTED, List.of(observed))
                          .containsAll(EXPECTED) ? Set.of() : EXPECTED;
    }

    @Test
    void theNestedBinaryNameSatisfiesIt() {
        assertThat(missingWith(reportedClass("TEST-whatever.xml", "p.Outer$Inner", 1))).isEmpty();
    }

    @Test
    void theOuterClassNameSatisfiesIt() {
        assertThat(missingWith(reportedClass("TEST-p.Outer.xml", "p.Outer", 3))).isEmpty();
    }

    @Test
    void theReportFileNamedAfterTheNestedClassSatisfiesIt() {
        assertThat(missingWith(reportedClass("TEST-p.Outer$Inner.xml", "somethingElse", 1))).isEmpty();
    }

    @Test
    void aNestedClassOfAnotherOuterClassDoesNot() {
        assertThat(missingWith(reportedClass("TEST-p.Other$Inner.xml", "p.Other$Inner", 1))).containsExactly("p.Outer$Inner");
    }

    @Test
    void aSiblingNestedClassDoesNotEither() {
        assertThat(missingWith(reportedClass("TEST-p.Outer$Other.xml", "p.Outer$Other", 1))).containsExactly("p.Outer$Inner");
    }

    @Test
    void aNestedNameSatisfiesAnExpectationOfTheOuterClass() {
        assertThat(ReportedSet.reported(Set.of("p.Outer"), List.of(reportedClass("TEST-p.Outer$Inner.xml", "p.Outer$Inner", 1)))).containsExactly("p.Outer");
    }

    @Test
    void aReportWithNoTestcaseSatisfiesNothing() {
        assertThat(missingWith(reportedClass("TEST-p.Outer$Inner.xml", "p.Outer$Inner", 0))).containsExactly("p.Outer$Inner");
    }
}

package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// I4 (S34, VR3, #128; CTO ruling 2026-12-13): a report is identified by the name in its file `TEST-<name>.xml`, as it stands:
/// no name is cut at a `$`, so the file of a static member class run by its own path is that class's identity.
class NestedClassMatchesTest {
    private static ReportedClass report(String file, int testcases) {
        return ReportedClass.reportedClass(file, testcases).unwrap();
    }

    @Test
    void theOuterClassFileIsTheOuterClass() {
        assertThat(ReportedSet.reported(List.of(report("TEST-p.Outer.xml", 3)))).containsExactly("p.Outer");
    }

    @Test
    void theFileOfAStaticMemberClassIsItsOwnIdentity() {
        assertThat(ReportedSet.reported(List.of(report("TEST-p.Outer$Inner.xml", 1)))).containsExactly("p.Outer$Inner");
    }

    /// CTO ruling 2026-12-13 (#342): the outer's file whose last-written set is the outer's own empty one still reports the class.
    @Test
    void anOuterReportWhoseLastWrittenSetHasNoTestcaseStillReportsTheClass() {
        assertThat(ReportedSet.reported(List.of(report("TEST-p.Outer.xml", 0)))).containsExactly("p.Outer");
    }
}

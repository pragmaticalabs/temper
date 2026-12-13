package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;


/// The classes a run reported (VR3, I3, I4), each by its [ReportIdentity]: the top-level class its report file is
/// named after. A report with no `<testcase>` reports nothing (G3). A report no expectation claims stays in the set
/// under its own identity, so the set difference on the other side is the drift.
public sealed interface ReportedSet {
    static Set<String> reported(List<ReportedClass> observed) {
        return observed.stream()
                       .filter(report -> report.testcases() > 0)
                       .map(ReportIdentity::of)
                       .collect(Collectors.toUnmodifiableSet());
    }

    record unused() implements ReportedSet {}
}

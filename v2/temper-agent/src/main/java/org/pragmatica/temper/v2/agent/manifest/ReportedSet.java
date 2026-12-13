package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;


/// The classes a run reported (VR3, I3, I4), each by its [ReportIdentity]: the class its report file is named after. A report is present whatever its `<testcase>` count (CTO ruling 2026-12-13, #342):
/// FI13 SUSPENDED until the report overwrite is fixed at source (#342 follow-up). Surefire leaves the sets of an `@Nested` class in the
/// outer's one file and the last written can be the outer's empty set, which on disk is the same as a class whose discovery broke; while
/// that holds, "no testcase = missing" would fail good runs at random. Rule 5 still fails a run no report of which holds a testcase.
/// A report no expectation claims stays in the set
/// under its own identity, so the set difference on the other side is the drift.
public sealed interface ReportedSet {
    static Set<String> reported(List<ReportedClass> observed) {
        return observed.stream()
                       .map(ReportedClass::identity)
                       .collect(Collectors.toUnmodifiableSet());
    }

    record unused() implements ReportedSet {}
}

package org.pragmatica.temper.v2.agent.manifest;

import java.util.List;
import java.util.Set;

/// STUB (red commit): reports nothing.
public sealed interface ReportedSet {
    static Set<String> reported(Set<String> expected, List<ReportedClass> observed) {
        return Set.of();
    }

    record unused() implements ReportedSet {}
}

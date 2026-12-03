package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClasses;

/// STUB (RED commit): a gate that finds nothing.
final class TermsGate {
    private TermsGate() {}

    record Policy(Set<String> pinned, List<String> meminfoExceptions, int ceiling) {
        static Policy policy(Set<String> pinned, List<String> meminfoExceptions, int ceiling) {
            return new Policy(pinned, meminfoExceptions, ceiling);
        }
    }

    static int committedCeiling() {
        return 0;
    }

    static List<String> violations(JavaClasses classes, Policy policy) {
        return List.of();
    }
}

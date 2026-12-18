package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;

/// The live-deriver rule (C-445-1): a ticket's verdict is a fact of its seal, so the live rule tables are reached from the seal and from the named re-derive view, and from nowhere else.
/// A top-level class not in `ALLOWED` is red when it calls `VerdictRules.verdict`, `stored` or `firstMatch`, `CauseTable.cause`, or `StoredSeal.sealingRecord` or `sealingVerdict` (the seal's own wrappers of them).
/// The allowed classes are the tables themselves and `StoredSeal` (the seal), `Ticket` (a controller seal), `RecordTransaction` (the ingest of an agent's record) and `Rederivation` (the re-derive view).
/// The test is by top-level class (a lambda and a nested record belong to it), and sees a call or a method reference to the named methods. A tripwire for the read path re-deriving, not a proof: a derivation
/// through reflection, or by re-implementing a rule outside the tables, is not seen.
final class LiveDeriver {
    static final String RULES = "org.pragmatica.temper.v2.protocol.verdict.VerdictRules";
    static final String CAUSES = "org.pragmatica.temper.v2.protocol.verdict.CauseTable";
    static final String SEAL = "org.pragmatica.temper.v2.protocol.verdict.StoredSeal";
    static final Set<String> ALLOWED = Set.of(RULES,
                                              CAUSES,
                                              SEAL,
                                              "org.pragmatica.temper.v2.controller.Ticket",
                                              "org.pragmatica.temper.v2.temperd.agents.RecordTransaction",
                                              "org.pragmatica.temper.v2.controller.Rederivation");
    private static final Set<String> LIVE = Set.of(RULES + ".verdict",
                                                   RULES + ".stored",
                                                   RULES + ".firstMatch",
                                                   CAUSES + ".cause",
                                                   SEAL + ".sealingRecord",
                                                   SEAL + ".sealingVerdict");

    private LiveDeriver() {}

    static List<String> violations(JavaClasses classes) {
        return classes.stream()
                      .map(LiveDeriver::topLevel)
                      .filter(top -> !ALLOWED.contains(top))
                      .distinct()
                      .flatMap(top -> violationsOf(classes, top))
                      .sorted()
                      .toList();
    }

    /// Fixtures stand in for an allowed class by being named in `allowed`: the same rule over a different allow list.
    static List<String> violations(JavaClasses classes, Set<String> allowed) {
        return classes.stream()
                      .map(LiveDeriver::topLevel)
                      .filter(top -> !allowed.contains(top))
                      .distinct()
                      .flatMap(top -> violationsOf(classes, top))
                      .sorted()
                      .toList();
    }

    private static Stream<String> violationsOf(JavaClasses classes, String top) {
        return classes.stream()
                      .filter(type -> topLevel(type).equals(top))
                      .flatMap(LiveDeriver::accesses)
                      .filter(LiveDeriver::derives)
                      .map(access -> top + " calls " + access.getTargetOwner().getSimpleName() + "." + access.getTarget().getName())
                      .distinct();
    }

    private static Stream<JavaAccess<?>> accesses(JavaClass type) {
        return Stream.<Set<? extends JavaAccess<?>>>of(type.getMethodCallsFromSelf(), type.getMethodReferencesFromSelf())
                     .flatMap(Set::stream)
                     .map(access -> (JavaAccess<?>) access);
    }

    private static boolean derives(JavaAccess<?> access) {
        return LIVE.contains(access.getTargetOwner().getName() + "." + access.getTarget().getName());
    }

    private static String topLevel(JavaClass type) {
        return type.getName().replaceFirst("\\$.*$", "");
    }
}

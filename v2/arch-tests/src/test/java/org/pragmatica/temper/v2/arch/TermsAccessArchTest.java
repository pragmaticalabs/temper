package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.core.importer.ImportOption;

import static org.assertj.core.api.Assertions.assertThat;

/// The call gate (CTO, A-G4 r4): every class of every v2 module is checked by `TermsGate` against the pinned set and the
/// meminfo exception list below. The rules and their failure inputs are in `TermsGate` and `TermsGateTest`; this test applies
/// them to the real classes. `DoNotIncludeTests` leaves out this module's own test classes and fixtures.
@AnalyzeClasses(packages = "org.pragmatica.temper", importOptions = ImportOption.DoNotIncludeTests.class)
class TermsAccessArchTest {
    /// The classes that may call TermsClient: the agent's poll and start classes. Neither exists on main yet, so the set is
    /// empty; T3 adds them (fully-qualified class names; a name that is not among the analysed classes is red).
    static final Set<String> PINNED = Set.of();

    /// `<package path>/<File>.java:<symbol>` of each site that still names `/proc/meminfo` and moves behind TermsClient in
    /// T3 (CTO ruling C-AG4-T1). Empty on main. S2's sites (WP1 HostPath.MEMINFO / MemInfo, WP3 Admission) are added when T1
    /// is rebased onto the merged S2, together with the ceiling (`meminfo-exception-ceiling.txt`). The list can only shrink:
    /// T3 is done when it is empty.
    static final List<String> MEMINFO_EXCEPTIONS = List.of();

    @ArchTest
    static void everyV2Class_obeysTheCallGate(JavaClasses classes) {
        var policy = TermsGate.Policy.policy(PINNED, MEMINFO_EXCEPTIONS, TermsGate.committedCeiling());

        assertThat(TermsGate.violations(classes, policy)).isEmpty();
    }

    /// Instrument check: the gate looks at something. A classpath that lost the client or the protocol module would
    /// make the rule above vacuously green.
    @ArchTest
    static void theAnalysedSet_holdsTheClientAndTheProtocol(JavaClasses classes) {
        assertThat(classes.contain("org.pragmatica.temper.v2.terms.TermsClient")).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.protocol.spec.Spec")).isTrue();
    }
}

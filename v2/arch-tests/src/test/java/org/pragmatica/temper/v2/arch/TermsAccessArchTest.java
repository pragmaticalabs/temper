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

    /// The meminfo exception CEILING (CTO ruling C-AG4-T1): exactly the sites that may keep reading `/proc/meminfo` until T3
    /// moves them behind TermsClient, as `<package path>/<File>.java:<symbol>`, and no others:
    /// - WP1 `seam/HostPath.java`: `<clinit>`, the static initializer that builds the `MEMINFO` enum constant (the site list sees one site per
    ///   method, so `hostPathInitializer_namesMeminfoExactlyOnce` pins that it names the path once);
    /// - WP1 `memory/MemInfo.java`: `memInfo(files)`, which reads it;
    /// - WP3 `book/Admission.java`: `memTotal`, which calls `MemInfo.memInfo`.
    /// They appear once WP1 and WP3 merge (T1 rebases onto the merged S2); on main none exists, and an absent entry is allowed
    /// until the agent package is among the analysed classes, from when an entry without a site is red (STALE-EXCEPTION). Any
    /// other site is red; this list must equal `meminfo-exception-ceiling.txt`, so a site added here is red until the ceiling
    /// file is edited too. The list can only shrink: T3 is done when it is empty.
    static final List<String> MEMINFO_EXCEPTIONS = List.of("org/pragmatica/temper/v2/agent/seam/HostPath.java:<clinit>",
                                                           "org/pragmatica/temper/v2/agent/memory/MemInfo.java:memInfo",
                                                           "org/pragmatica/temper/v2/agent/book/Admission.java:memTotal");

    @ArchTest
    static void everyV2Class_obeysTheCallGate(JavaClasses classes) {
        var policy = TermsGate.Policy.policy(PINNED, MEMINFO_EXCEPTIONS, TermsGate.committedCeiling(), TermsGate.agentPresent(classes));

        assertThat(TermsGate.violations(classes, policy)).isEmpty();
    }

    /// C-AG4-T1: the `<clinit>` entry covers exactly one naming. A second static field naming `/proc/meminfo` in HostPath loads it
    /// again in the same initializer, which the one-site entry would hide; this makes it red.
    @ArchTest
    static void hostPathInitializer_namesMeminfoExactlyOnce(JavaClasses classes) {
        assertThat(TermsGate.meminfoLoads(classes, "org.pragmatica.temper.v2.agent.seam.HostPath", "<clinit>")).isEqualTo(1);
    }

    /// Instrument check: the gate looks at something. A classpath that lost the client or the protocol module would
    /// make the rule above vacuously green.
    @ArchTest
    static void theAnalysedSet_holdsTheClientAndTheProtocol(JavaClasses classes) {
        assertThat(classes.contain("org.pragmatica.temper.v2.terms.TermsClient")).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.protocol.spec.Spec")).isTrue();
    }

    /// Instrument check for the exemption: it names classes that exist, so a renamed or removed client class cannot leave a
    /// name that exempts nothing (and a class added to the client module is gated until it is listed).
    @ArchTest
    static void theExemptClasses_areTheClientModulesClasses(JavaClasses classes) {
        assertThat(TermsGate.CLIENT_CLASSES).isNotEmpty().allMatch(classes::contain);
    }
}

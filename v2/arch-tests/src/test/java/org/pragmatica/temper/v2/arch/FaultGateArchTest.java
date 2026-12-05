package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static org.assertj.core.api.Assertions.assertThat;

/// The log gate on the real classes (rules and failure inputs: `FaultGate`, `FaultGateTest`): no temperd route factory builds a router
/// past `FaultLog`, and no alarm list is served past it. A new route that builds its own router, with a 500 of its own, is red here.
@AnalyzeClasses(packages = "org.pragmatica.temper", importOptions = ImportOption.DoNotIncludeTests.class)
class FaultGateArchTest {
    @ArchTest
    static void everyRouterAndAlarmList_passesThroughFaultLog(JavaClasses classes) {
        assertThat(FaultGate.violations(classes)).isEmpty();
    }

    /// Instrument check: the gate looks at something. A classpath that lost temperd, or a gate that no longer recognises a factory,
    /// would make the rule above vacuously green.
    @ArchTest
    static void theAnalysedSet_holdsFaultLogAndTheRouteFactories(JavaClasses classes) {
        assertThat(classes.contain(FaultGate.FAULT_LOG)).isTrue();
        assertThat(FaultGate.factories(classes)).hasSizeGreaterThanOrEqualTo(6);
    }
}

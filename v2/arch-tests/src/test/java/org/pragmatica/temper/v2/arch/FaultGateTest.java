package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.archfixtures.BuildsRouterPastTheGate;
import org.pragmatica.temper.archfixtures.Clean;
import org.pragmatica.temper.archfixtures.FactoryPastTheGate;
import org.pragmatica.temper.archfixtures.ServesAlarmsPastTheGate;

import static org.assertj.core.api.Assertions.assertThat;

/// The log gate's failure inputs, run on fixture classes outside the real set: each planted violation must produce its own violation
/// (RED for the real test), the control none. A gate that cannot go red proves nothing about the real set staying green.
class FaultGateTest {
    private static JavaClasses classes(Class<?>... types) {
        return new ClassFileImporter().importClasses(types);
    }

    @Test
    void aClassThatBuildsItsOwnRouter_isRed() {
        assertThat(FaultGate.violations(classes(BuildsRouterPastTheGate.class))).singleElement().asString().startsWith("ROUTER ");
    }

    @Test
    void aRouteFactoryThatDoesNotUseFaultLog_isRed() {
        assertThat(FaultGate.violations(classes(FactoryPastTheGate.class))).singleElement().asString().startsWith("FACTORY ");
    }

    @Test
    void anAlarmListServedWithoutFaultLog_isRed() {
        assertThat(FaultGate.violations(classes(ServesAlarmsPastTheGate.class))).singleElement().asString().startsWith("ALARM ");
    }

    @Test
    void aCleanClass_isGreen() {
        assertThat(FaultGate.violations(classes(Clean.class))).isEmpty();
    }
}

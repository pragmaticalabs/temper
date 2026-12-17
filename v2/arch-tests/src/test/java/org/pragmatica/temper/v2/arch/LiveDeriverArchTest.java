package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static org.assertj.core.api.Assertions.assertThat;

/// C-445-1 applied to the real classes: no production class reaches the live verdict and cause tables but the seal and the re-derive view (see `LiveDeriver`). `DoNotIncludeTests` leaves out this module's own fixtures.
@AnalyzeClasses(packages = "org.pragmatica.temper", importOptions = ImportOption.DoNotIncludeTests.class)
class LiveDeriverArchTest {
    @ArchTest
    static void noReadPathReachesTheLiveDeriver(JavaClasses classes) {
        assertThat(LiveDeriver.violations(classes)).isEmpty();
    }

    /// Instrument check: the allowed classes and the read path are in the analysed set. A classpath that lost the controller or the daemon would make the rule above vacuously green.
    @ArchTest
    static void theAnalysedSet_holdsTheTablesTheSealAndTheReadPath(JavaClasses classes) {
        LiveDeriver.ALLOWED.forEach(name -> assertThat(classes.contain(name)).as(name).isTrue());
        assertThat(classes.contain("org.pragmatica.temper.v2.controller.Reading")).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.temperd.tickets.Tickets")).isTrue();
    }
}

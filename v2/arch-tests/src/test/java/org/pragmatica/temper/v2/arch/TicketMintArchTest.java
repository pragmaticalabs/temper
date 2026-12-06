package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V211-MINT applied to the real classes: no production class other than `TicketId` mints a ticket id (see `TicketMint`).
/// `DoNotIncludeTests` leaves out this module's own fixtures.
@AnalyzeClasses(packages = "org.pragmatica.temper", importOptions = ImportOption.DoNotIncludeTests.class)
class TicketMintArchTest {
    @ArchTest
    static void noProductionClassMintsATicketIdButTicketId(JavaClasses classes) {
        assertThat(TicketMint.violations(classes)).isEmpty();
    }

    /// Instrument check: the rule looks at the id and at the two classes that once minted it. A classpath that lost the protocol
    /// or the daemon would make the rule above vacuously green.
    @ArchTest
    static void theAnalysedSet_holdsTicketIdAndTheDaemonsTicketClasses(JavaClasses classes) {
        assertThat(classes.contain(TicketMint.TICKET_ID)).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.temperd.tickets.Tickets")).isTrue();
        assertThat(classes.contain("org.pragmatica.temper.v2.temperd.tickets.Refusals")).isTrue();
    }
}

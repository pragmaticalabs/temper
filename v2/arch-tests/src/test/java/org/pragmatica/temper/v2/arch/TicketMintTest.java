package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.archfixtures.ConstructsATicketId;
import org.pragmatica.temper.archfixtures.DrawsAUuidForAStagingName;
import org.pragmatica.temper.archfixtures.MintsFromASecureRandomInALambda;
import org.pragmatica.temper.archfixtures.MintsFromAUuid;
import org.pragmatica.temper.archfixtures.ParsesAnIdItWasGiven;

import static org.assertj.core.api.Assertions.assertThat;

/// The mint rules' failure inputs (C-V211-MINT), run on fixture classes outside the real set: each planted mint must be red, the
/// controls green. A rule that cannot go red proves nothing about the real set staying green.
class TicketMintTest {
    private static JavaClasses classes(Class<?>... types) {
        return new ClassFileImporter().importClasses(types);
    }

    @Test
    void aUuidParsedAsATicketId_isRed() {
        assertThat(TicketMint.violations(classes(MintsFromAUuid.class))).containsExactly("OWN-MINT " + MintsFromAUuid.class.getName());
    }

    @Test
    void aSecureRandomDrawnInTheClassAndBuiltInALambda_isRed() {
        assertThat(TicketMint.violations(classes(MintsFromASecureRandomInALambda.class)))
                .containsExactly("OWN-MINT " + MintsFromASecureRandomInALambda.class.getName());
    }

    @Test
    void theTicketIdConstructorCalledOutsideTicketId_isRed() {
        assertThat(TicketMint.violations(classes(ConstructsATicketId.class))).containsExactly("CONSTRUCTOR " + ConstructsATicketId.class.getName());
    }

    @Test
    void aUuidDrawnForAStagingName_isGreen() {
        assertThat(TicketMint.violations(classes(DrawsAUuidForAStagingName.class))).isEmpty();
    }

    @Test
    void anIdParsedFromWhatWasGiven_isGreen() {
        assertThat(TicketMint.violations(classes(ParsesAnIdItWasGiven.class))).isEmpty();
    }
}

package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.archfixtures.FindsTheHashCharacter;
import org.pragmatica.temper.archfixtures.JoinsAnIdWithAHash;
import org.pragmatica.temper.archfixtures.NamesATestThroughTestId;

import static org.assertj.core.api.Assertions.assertThat;

/// The spelling rule's failure inputs (C-V209-ACCEPT L1), run on fixture classes outside the real set: each planted spelling must be
/// red, the control green. A rule that cannot go red proves nothing about the real set staying green.
class TestIdSpellingTest {
    private static JavaClasses classes(Class<?>... types) {
        return new ClassFileImporter().importClasses(types);
    }

    private static boolean everywhere(String className) {
        return true;
    }

    @Test
    void anIdJoinedWithAHashString_isRed() {
        assertThat(TestIdSpelling.violations(classes(JoinsAnIdWithAHash.class), TestIdSpellingTest::everywhere))
                .containsExactly("STRING-ID " + JoinsAnIdWithAHash.class.getName());
    }

    @Test
    void anIdTakenApartAtTheHashCharacter_isRed() {
        assertThat(TestIdSpelling.violations(classes(FindsTheHashCharacter.class), TestIdSpellingTest::everywhere))
                .containsExactly("CHAR-ID " + FindsTheHashCharacter.class.getName());
    }

    @Test
    void aTestNamedThroughTestId_isGreen() {
        assertThat(TestIdSpelling.violations(classes(NamesATestThroughTestId.class), TestIdSpellingTest::everywhere)).isEmpty();
    }

    @Test
    void aSpellingOutsideTheTallyAndMutatePackages_isNotThisRulesBusiness() {
        assertThat(TestIdSpelling.violations(classes(JoinsAnIdWithAHash.class), TestIdSpelling::inTallyOrMutate)).isEmpty();
    }
}

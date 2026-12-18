package org.pragmatica.temper.v2.arch;

import java.util.Set;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;
import org.pragmatica.temper.archfixtures.ReadsTheStoredSeal;
import org.pragmatica.temper.archfixtures.RederivesTheCauseOnRead;
import org.pragmatica.temper.archfixtures.RederivesTheVerdictInALambda;
import org.pragmatica.temper.archfixtures.SealsThroughTheSealWrapper;

import static org.assertj.core.api.Assertions.assertThat;

/// The live-deriver rule's failure inputs (C-445-1), run on fixture classes outside the real set: a read that calls the verdict table, the cause table (also in a lambda) or the seal's wrapper is red; a class that only
/// reads a stored seal is green, and a class on the allow list may derive. A rule that cannot go red proves nothing about the real set staying green.
class LiveDeriverTest {
    private static JavaClasses classes(Class<?>... types) {
        return new ClassFileImporter().importClasses(types);
    }

    @Test
    void aReadThatCallsTheVerdictTableInALambda_isRed() {
        assertThat(LiveDeriver.violations(classes(RederivesTheVerdictInALambda.class), Set.of()))
                .containsExactly(RederivesTheVerdictInALambda.class.getName() + " calls VerdictRules.verdict");
    }

    @Test
    void aReadThatCallsTheCauseTable_isRed() {
        assertThat(LiveDeriver.violations(classes(RederivesTheCauseOnRead.class), Set.of()))
                .containsExactly(RederivesTheCauseOnRead.class.getName() + " calls CauseTable.cause");
    }

    @Test
    void aReadThatCallsTheSealWrapper_isRed() {
        assertThat(LiveDeriver.violations(classes(SealsThroughTheSealWrapper.class), Set.of()))
                .containsExactly(SealsThroughTheSealWrapper.class.getName() + " calls StoredSeal.sealingRecord");
    }

    @Test
    void aReadOfTheStoredSeal_isGreen() {
        assertThat(LiveDeriver.violations(classes(ReadsTheStoredSeal.class), Set.of())).isEmpty();
    }

    @Test
    void anAllowedClassMayDerive() {
        assertThat(LiveDeriver.violations(classes(RederivesTheVerdictInALambda.class), Set.of(RederivesTheVerdictInALambda.class.getName()))).isEmpty();
    }

    @Test
    void theRealAllowList_namesNoFixture() {
        assertThat(LiveDeriver.violations(classes(RederivesTheVerdictInALambda.class))).hasSize(1);
    }
}

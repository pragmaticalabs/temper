package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// MU5 (D1299, #162): a multi-module spec runs its MUTANT builds with `-Dmaven.test.failure.ignore=true`, so a red upstream
/// module does not stop the downstream ones; a single-module spec does not get it.
class MultiModuleFailureIgnoreTest {
    private static final List<String> IGNORE = List.of("-Dmaven.test.failure.ignore=true");

    @Test
    void alsoMakeInExtraIsMultiModule() {
        assertThat(MutateArgs.failureIgnore("integrations/utility", List.of("-am"))).isEqualTo(IGNORE);
        assertThat(MutateArgs.failureIgnore("integrations/utility", List.of("-amd"))).isEqualTo(IGNORE);
        assertThat(MutateArgs.failureIgnore("a", List.of("--also-make"))).isEqualTo(IGNORE);
        assertThat(MutateArgs.failureIgnore("a", List.of("--also-make-dependents"))).isEqualTo(IGNORE);
    }

    @Test
    void aCommaListInPlIsMultiModule() {
        assertThat(MutateArgs.failureIgnore("core,integrations/utility", List.of())).isEqualTo(IGNORE);
    }

    @Test
    void aSingleModuleSpecGetsNoFlag() {
        assertThat(MutateArgs.failureIgnore("integrations/utility", List.of())).isEmpty();
        assertThat(MutateArgs.failureIgnore("integrations/utility", List.of("-o", "-fae"))).isEmpty();
    }

    @Test
    void anAlreadyIgnoringSpecIsNotGivenTheFlagTwice() {
        assertThat(MutateArgs.failureIgnore("a,b", List.of("-Dmaven.test.failure.ignore=true"))).isEmpty();
    }
}

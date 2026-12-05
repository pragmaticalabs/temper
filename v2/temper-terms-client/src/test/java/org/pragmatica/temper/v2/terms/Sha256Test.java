package org.pragmatica.temper.v2.terms;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// `Sha256` holds exactly 64 lowercase hex characters, by every way in (C-WP9-TERMS E3).
class Sha256Test {
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    void sixtyFourLowercaseHex_isAccepted() {
        Sha256.sha256(DIGEST).onSuccess(value -> assertThat(value.value()).isEqualTo(DIGEST));
        assertThat(Sha256.sha256(DIGEST).isSuccess()).isTrue();
        assertThat(Sha256.sha256("0".repeat(64)).isSuccess()).isTrue();
        assertThat(Sha256.sha256("f".repeat(64)).isSuccess()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "ba78", "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD", "ga7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                            " ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015a", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad\n"})
    void anythingElse_isRefused(String raw) {
        assertThat(Sha256.sha256(raw).isFailure()).as("'" + raw + "'").isTrue();
    }

    @Test
    void sixtyThreeAndSixtyFiveCharacters_areRefused() {
        assertThat(Sha256.sha256("a".repeat(63)).isFailure()).isTrue();
        assertThat(Sha256.sha256("a".repeat(65)).isFailure()).isTrue();
    }

    @Test
    void canonicalConstructor_refusesWhatTheFactoryRefuses() {
        assertThatThrownBy(() -> new Sha256("not a digest")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new Sha256("A".repeat(64))).isInstanceOf(RuntimeException.class);
    }
}

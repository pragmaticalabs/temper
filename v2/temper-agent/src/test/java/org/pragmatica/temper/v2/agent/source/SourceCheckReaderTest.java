package org.pragmatica.temper.v2.agent.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceCheckReaderTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void theExpectedHeadAndACleanTreeIsOk() {
        assertThat(SourceCheckReader.read(SHA, SHA + "\n", "0\n").unwrap()).isEqualTo(SourceOutcome.OK);
    }

    @Test
    void anotherHeadIsAMismatchEvenOnADirtyTree() {
        assertThat(SourceCheckReader.read(SHA, "0123456\n", "3\n").unwrap()).isEqualTo(SourceOutcome.HEAD_MISMATCH);
    }

    @Test
    void aPorcelainLineMakesTheTreeDirty() {
        assertThat(SourceCheckReader.read(SHA, SHA + "\n", "1\n").unwrap()).isEqualTo(SourceOutcome.DIRTY);
    }

    @Test
    void anEmptyHeadIsAFailureNotOk() {
        assertThat(SourceCheckReader.read(SHA, "", "0\n").isFailure()).isTrue();
    }

    @Test
    void anUnreadableDirtyFigureIsAFailureNotClean() {
        assertThat(SourceCheckReader.read(SHA, SHA + "\n", "").isFailure()).isTrue();
        assertThat(SourceCheckReader.read(SHA, SHA + "\n", "many\n").isFailure()).isTrue();
    }
}

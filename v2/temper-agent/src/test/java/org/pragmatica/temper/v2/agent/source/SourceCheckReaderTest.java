package org.pragmatica.temper.v2.agent.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceCheckReaderTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    @Test
    void theExpectedHeadAndACleanTreeIsOk() {
        assertThat(SourceCheckReader.read(SHA, "HEAD " + SHA + "\n").unwrap()).isEqualTo(SourceOutcome.OK);
    }

    @Test
    void anotherHeadIsAMismatchEvenOnADirtyTree() {
        assertThat(SourceCheckReader.read(SHA, "HEAD 0123456\n M a.txt\n").unwrap()).isEqualTo(SourceOutcome.HEAD_MISMATCH);
    }

    @Test
    void aPorcelainLineMakesTheTreeDirty() {
        assertThat(SourceCheckReader.read(SHA, "HEAD " + SHA + "\n?? new.txt\n").unwrap()).isEqualTo(SourceOutcome.DIRTY);
    }

    @Test
    void textWithoutAHeadLineIsAFailureNotOk() {
        assertThat(SourceCheckReader.read(SHA, " M a.txt\n").isFailure()).isTrue();
        assertThat(SourceCheckReader.read(SHA, "").isFailure()).isTrue();
    }
}

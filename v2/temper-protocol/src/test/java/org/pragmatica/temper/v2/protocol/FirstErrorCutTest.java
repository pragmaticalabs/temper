package org.pragmatica.temper.v2.protocol;

import java.nio.charset.StandardCharsets;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.record.Summary;

import static org.assertj.core.api.Assertions.assertThat;

/// VR1 summary: at most 50 failing tests, and a first error of at most 4 KiB cut on a line boundary (#69), never half a line.
class FirstErrorCutTest {
    private static String lines(int count, int width) {
        return IntStream.range(0, count).mapToObj(i -> "x".repeat(width - 1) + "\n").reduce("", String::concat);
    }

    private static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    @Test
    void failures_areCutAtFifty() {
        var failures = IntStream.range(0, 80).mapToObj(i -> "T#" + i).toList();

        assertThat(Summary.summary(failures, "").failures()).hasSize(50).first().isEqualTo("T#0");
    }

    @Test
    void errorWithinTheLimit_isKeptWhole() {
        var error = lines(40, 100);

        assertThat(Summary.summary(java.util.List.of(), error).firstError()).isEqualTo(error);
    }

    @Test
    void errorOverTheLimit_isCutOnALineBoundary() {
        var error = lines(60, 100);
        var cut = Summary.summary(java.util.List.of(), error).firstError();

        assertThat(bytes(cut)).isLessThanOrEqualTo(4096);
        assertThat(cut).endsWith("\n").isEqualTo(error.substring(0, cut.length()));
        assertThat(cut.length() % 100).isZero();
        assertThat(cut.length()).isEqualTo(4000);
    }

    @Test
    void multiByteLines_areCutByBytes_notCharacters() {
        var error = ("é".repeat(49) + "\n").repeat(60);
        var cut = Summary.summary(java.util.List.of(), error).firstError();

        assertThat(bytes(cut)).isLessThanOrEqualTo(4096);
        assertThat(cut).endsWith("\n");
        assertThat(bytes(cut) % 99).isZero();
    }

    @Test
    void aFirstLineOverTheLimit_isCutAtACodePointBoundary() {
        var cut = Summary.summary(java.util.List.of(), "é".repeat(3000)).firstError();

        assertThat(bytes(cut)).isLessThanOrEqualTo(4096);
        assertThat(cut).isEqualTo("é".repeat(2048));
    }
}

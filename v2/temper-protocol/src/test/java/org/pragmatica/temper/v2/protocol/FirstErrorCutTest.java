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

    /// su_gt1: whole lines summing to exactly the byte limit are all kept (the limit is inclusive).
    @Test
    void linesSummingExactlyToTheLimit_areKept() {
        var fits = lines(2, 2048);
        var cut = Summary.summary(java.util.List.of(), fits + "tail\n").firstError();
        assertThat(bytes(fits)).isEqualTo(4096);
        assertThat(cut).isEqualTo(fits);
    }

    /// su_b2: a code point in U+0800..U+0FFF is three bytes in UTF-8 (the Thai letter U+0E01).
    @Test
    void threeByteCodePoints_areCountedAsThree() {
        var cut = Summary.summary(java.util.List.of(), "\u0e01".repeat(1366)).firstError();
        assertThat(bytes(cut)).isLessThanOrEqualTo(4096);
        assertThat(cut).isEqualTo("\u0e01".repeat(1365));
    }

    /// su_b3: a code point from U+10000 up is four bytes in UTF-8 (an emoji, a surrogate pair in Java).
    @Test
    void fourByteCodePoints_areCountedAsFour() {
        var emoji = new String(Character.toChars(0x1F600));
        var cut = Summary.summary(java.util.List.of(), emoji.repeat(1025)).firstError();
        assertThat(bytes(cut)).isLessThanOrEqualTo(4096);
        assertThat(cut).isEqualTo(emoji.repeat(1024));
    }
}

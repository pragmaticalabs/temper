package org.pragmatica.temper.v2.cli.adapter;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// L3 (C-V214D): `ControllerClient.segment` percent-encodes what would change a path or a query: `/`, `?`, `#`, space and `%`.
/// Removing the encoding turns each assertion red.
class SegmentEncodingTest {
    @Test
    void slash_isEncoded_soAnIdCannotAddASegment() {
        assertThat(ControllerClient.segment("a/b")).isEqualTo("a%2Fb");
    }

    @Test
    void questionMark_isEncoded_soAnIdCannotStartAQuery() {
        assertThat(ControllerClient.segment("a?lane=x")).isEqualTo("a%3Flane%3Dx");
    }

    @Test
    void hash_isEncoded_soAnIdCannotStartAFragment() {
        assertThat(ControllerClient.segment("a#b")).isEqualTo("a%23b");
    }

    @Test
    void space_isEncodedAsPercent20_notPlus() {
        assertThat(ControllerClient.segment("a b")).isEqualTo("a%20b");
    }

    @Test
    void percent_isEncoded_soAnIdCannotSmuggleAnEscape() {
        assertThat(ControllerClient.segment("a%2Fb")).isEqualTo("a%252Fb");
    }

    @Test
    void aPlainId_isUnchanged() {
        assertThat(ControllerClient.segment("t-1_a.b")).isEqualTo("t-1_a.b");
    }
}

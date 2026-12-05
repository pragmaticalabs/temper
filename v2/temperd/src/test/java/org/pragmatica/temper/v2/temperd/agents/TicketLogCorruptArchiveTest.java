package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// TicketLogCorruptArchiveTest (delta-log-laneclose 1.5): one byte of the stored archive flipped inside the `log` member. The tar still
/// parses and its `log` is present, so only the recomputed sha256 against `archive.sha256` can refuse it: 500 `archive-corrupt`, never the
/// flipped log.
class TicketLogCorruptArchiveTest extends TicketLogTestBase {
    @Test
    void oneFlippedByte_is500ArchiveCorrupt_notTheLog() throws Exception {
        arrangeIngested();
        sql("UPDATE blobs SET content = set_byte(content, 520, get_byte(content, 520) # 1) WHERE sha256 = '" + sha256(archive) + "'");

        var answer = log(ID);

        assertThat(answer.statusCode()).isEqualTo(500);
        assertThat(answer.body()).contains("archive-corrupt").doesNotContain("ine one");
    }
}

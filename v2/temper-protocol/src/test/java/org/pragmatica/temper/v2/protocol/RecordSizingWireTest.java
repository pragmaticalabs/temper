package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// Auto-sizing S1 (asz1 design section 1), stored-format compatibility: `mem_pinned_max_bytes`, `mem_sampled_seconds` and `mem_own_oom_kills` follow `mem_anon_end_bytes` on the wire, in that order. A figure the sampler could
/// not give is `null` on the wire and none in the record, never 0; a record from an agent that predates the fields has no keys and still reads (the protocol mapper ignores unknown keys, so an old controller reads a new record too).
/// The new keys are asserted on the wire text, the way `RecordMemoryWireTest` pins the #470 keys; the accessors are lane B's to add.
class RecordSizingWireTest {
    private static final String NO_MEMORY = ",\"mem_peak_bytes\":null,\"mem_anon_end_bytes\":null}";
    private static final String NO_SIZING = ",\"mem_pinned_max_bytes\":null,\"mem_sampled_seconds\":null,\"mem_own_oom_kills\":null}";
    private static final String SIZING = ",\"mem_pinned_max_bytes\":6442450944,\"mem_sampled_seconds\":120,\"mem_own_oom_kills\":1}";

    private static String current() {
        return ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();
    }

    /// The record's text up to the first memory key: what any agent, old or new, wrote before the memory figures.
    private static String beforeMemory(String text) {
        return text.substring(0, text.indexOf(",\"mem_peak_bytes\""));
    }

    @Test
    void theSizingFigures_surviveTheJson_underTheirOwnKeys() {
        var stored = beforeMemory(current()) + ",\"mem_peak_bytes\":null,\"mem_anon_end_bytes\":null" + SIZING;
        var rewritten = ProtocolJson.mapper().writeAsString(ProtocolJson.mapper().readString(stored, TicketRecord.class).unwrap()).unwrap();

        assertThat(rewritten).endsWith(",\"mem_anon_end_bytes\":null" + SIZING);
    }

    @Test
    void aRecordWithoutTheFigures_writesAllThreeKeysAsNull_neverZero() {
        assertThat(current()).endsWith(NO_MEMORY.substring(0, NO_MEMORY.length() - 1) + NO_SIZING);
    }

    @Test
    void aRecordFromAnOldAgent_hasNoSizingKeys_andStillReads() {
        var old = beforeMemory(current()) + "}";
        var read = ProtocolJson.mapper().readString(old, TicketRecord.class).unwrap();

        assertThat(old).doesNotContain("mem_pinned_max_bytes").doesNotContain("mem_sampled_seconds").doesNotContain("mem_own_oom_kills");
        assertThat(read).isEqualTo(Rec.rec().exited(3).build());
    }
}

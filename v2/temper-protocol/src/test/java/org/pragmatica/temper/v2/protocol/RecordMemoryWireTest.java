package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// #470, stored-format compatibility: `mem_peak_bytes` and `mem_anon_end_bytes` are the job cgroup's end readings. A figure that could not be read is `null` on the wire and none in the record, never 0
/// (C-S2-HOSTREAD); a record stored before the fields has no key and still reads, with none; a figure survives the JSON.
class RecordMemoryWireTest {
    private static final String NO_MEMORY = ",\"mem_peak_bytes\":null,\"mem_anon_end_bytes\":null,\"mem_pinned_max_bytes\":null,\"mem_sampled_seconds\":null,\"mem_own_oom_kills\":null}";

    @Test
    void aRecordWithoutTheReadings_writesBothKeysAsNull_neverZero() {
        var text = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();

        assertThat(text).endsWith(NO_MEMORY);
    }

    @Test
    void aRecordStoredBeforeTheFields_hasNoKeys_andReadsWithNone() {
        var current = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();
        var stored = current.substring(0, current.length() - NO_MEMORY.length()) + "}";
        var read = ProtocolJson.mapper().readString(stored, TicketRecord.class).unwrap();

        assertThat(stored).doesNotContain("mem_peak_bytes").doesNotContain("mem_anon_end_bytes");
        assertThat(read.memPeakBytes()).isEqualTo(Option.none());
        assertThat(read.memAnonEndBytes()).isEqualTo(Option.none());
        assertThat(read).isEqualTo(Rec.rec().exited(3).build());
    }

    @Test
    void theReadings_surviveTheJson_underTheirOwnKeys() {
        var measured = Rec.rec().exited(0).memory(3_000_000_000L, 1_200_000_000L).build();
        var text = ProtocolJson.mapper().writeAsString(measured).unwrap();

        assertThat(text).endsWith(",\"mem_peak_bytes\":3000000000,\"mem_anon_end_bytes\":1200000000,\"mem_pinned_max_bytes\":null,\"mem_sampled_seconds\":null,\"mem_own_oom_kills\":null}");
        assertThat(ProtocolJson.mapper().readString(text, TicketRecord.class).unwrap()).isEqualTo(measured);
    }

    @Test
    void oneReadingMayBeAbsentWhileTheOtherIsPresent() {
        var current = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();
        var half = current.substring(0, current.length() - NO_MEMORY.length()) + ",\"mem_peak_bytes\":7,\"mem_anon_end_bytes\":null,\"mem_pinned_max_bytes\":null,\"mem_sampled_seconds\":null,\"mem_own_oom_kills\":null}";
        var read = ProtocolJson.mapper().readString(half, TicketRecord.class).unwrap();

        assertThat(read.memPeakBytes()).isEqualTo(Option.some(7L));
        assertThat(read.memAnonEndBytes()).isEqualTo(Option.none());
    }
}

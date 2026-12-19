package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// #329, stored-format compatibility: `TicketRecord.cause` is written `"cause":null` when none (like `findings_absent`); the two memory figures of #470 follow it (`RecordMemoryWireTest`). A record stored before the field
/// existed has no such key and still reads, with no cause; stored records are hashed and served as their raw text, never re-written, so their hashes do not move.
/// A named cause survives the JSON.
class RecordCauseWireTest {
    private static final String NO_CAUSE = ",\"cause\":null,\"mem_peak_bytes\":null,\"mem_anon_end_bytes\":null,\"mem_pinned_max_bytes\":null,\"mem_sampled_seconds\":null,\"mem_own_oom_kills\":null}";

    @Test
    void aRecordWithoutACause_writesTheCauseKey_asNull() {
        var text = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();

        assertThat(text).endsWith(NO_CAUSE);
    }

    @Test
    void aRecordStoredBeforeTheField_hasNoCauseKey_andReadsWithNoCause() {
        var current = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();
        var stored = current.substring(0, current.length() - NO_CAUSE.length()) + "}";
        var read = ProtocolJson.mapper().readString(stored, TicketRecord.class).unwrap();

        assertThat(stored).doesNotContain("\"cause\":null");
        assertThat(read.cause()).isEqualTo(Option.none());
        assertThat(read).isEqualTo(Rec.rec().exited(3).build());
    }

    @Test
    void aNamedCause_survivesTheJson() {
        var named = Rec.rec().exited(7).cause("toolchain-missing").build();
        var text = ProtocolJson.mapper().writeAsString(named).unwrap();

        assertThat(text).contains(",\"cause\":\"toolchain-missing\",");
        assertThat(ProtocolJson.mapper().readString(text, TicketRecord.class).unwrap()).isEqualTo(named);
    }
}

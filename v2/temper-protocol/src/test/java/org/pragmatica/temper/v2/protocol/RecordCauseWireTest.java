package org.pragmatica.temper.v2.protocol;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// #329, stored-format compatibility: `TicketRecord.cause` is an `Option` that is absent on the wire when none, so a record written before the field existed (no
/// `cause`, and no `window_unreadable` either: that name never shipped) reads as one with no cause, and a record with no cause writes the same bytes as before (its
/// hash, taken over those bytes, does not move). A named cause survives the JSON.
class RecordCauseWireTest {
    @Test
    void aRecordWithoutACause_writesNoCauseKey_soItsBytesAreTheOldFormat() {
        var text = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();

        var fields = ProtocolJson.mapper().readString(text, Map.class).unwrap();

        assertThat(fields.keySet()).doesNotContain("cause", "window_unreadable");
    }

    @Test
    void aRecordWrittenBeforeTheField_readsWithNoCause() {
        var old = ProtocolJson.mapper().writeAsString(Rec.rec().exited(3).build()).unwrap();
        var read = ProtocolJson.mapper().readString(old, TicketRecord.class).unwrap();

        assertThat(read.cause()).isEqualTo(Option.none());
        assertThat(read).isEqualTo(Rec.rec().exited(3).build());
    }

    @Test
    void aNamedCause_survivesTheJson() {
        var named = Rec.rec().exited(7).cause("toolchain-missing").build();
        var text = ProtocolJson.mapper().writeAsString(named).unwrap();

        assertThat(ProtocolJson.mapper().readString(text, Map.class).unwrap()).containsEntry("cause", "toolchain-missing");
        assertThat(ProtocolJson.mapper().readString(text, TicketRecord.class).unwrap()).isEqualTo(named);
    }
}

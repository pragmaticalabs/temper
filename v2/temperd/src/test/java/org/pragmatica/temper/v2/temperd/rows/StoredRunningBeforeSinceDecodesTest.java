package org.pragmatica.temper.v2.temperd.rows;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.HostName;
import org.pragmatica.temper.v2.controller.TicketState.Running;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// #329: a `tickets` row RUNNING written by the codec of ae8d2f774 (no `at` in its `state_detail`) still decodes, with no `since`; the first poll that reads it sets its
/// `since` (first-seen) and every other path (cancel, `unknown[]`, an upload) reads it as before. The detail text is the stored encoding of that time, not built through the
/// record. A row written now keeps the accept time in `at` and reads it back.
class StoredRunningBeforeSinceDecodesTest {
    private static final String OLD_RUNNING = "{\"host\":\"bigboy\",\"epoch\":3,\"cancel_requested\":true}";
    private static final String OLD_RUNNING_NO_FLAG = "{\"host\":\"bigboy\",\"epoch\":3}";

    private static HostName bigboy() {
        return HostName.hostName("bigboy").unwrap();
    }

    @Test
    void aRunningRowStoredWithoutAt_decodesWithNoSince() {
        assertThat(StateCodec.decode("RUNNING", OLD_RUNNING).unwrap()).isEqualTo(Running.running(bigboy(), 3, true, Option.none()));
        assertThat(StateCodec.decode("RUNNING", OLD_RUNNING_NO_FLAG).unwrap()).isEqualTo(Running.running(bigboy(), 3, false, Option.none()));
    }

    @Test
    void aRunningRowWithSince_keepsItThroughTheCodec() {
        var since = UtcInstant.utcInstant("2026-12-12T05:00:00Z").unwrap();
        var state = Running.running(bigboy(), 3, false, Option.some(since));
        var columns = StateCodec.encode(state).unwrap();

        assertThat(columns.detail()).contains("\"at\":\"2026-12-12T05:00:00Z\"");
        assertThat(StateCodec.decode(columns.state(), columns.detail()).unwrap()).isEqualTo(state);
    }
}

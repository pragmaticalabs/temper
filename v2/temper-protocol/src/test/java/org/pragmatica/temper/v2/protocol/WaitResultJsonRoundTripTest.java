package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Option.none;

/// §10.3: the WaitResult is a typed JSON file; written and read back it is the same value, with every time a full UTC
/// instant and per-subject `last_read_at`, `observed_at`, `artifact_ended_at`.
class WaitResultJsonRoundTripTest {
    private static final Pattern TIME = Pattern.compile("^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?Z$");
    private static final org.pragmatica.json.JsonMapper MAPPER = ProtocolJson.mapper();

    private static WaitResult sample() {
        return WaitResult.waitResult(WaitEnd.ALL_TERMINAL,
                                     List.of(Subjects.ticket("t00000000001", WaitOutcome.LOST, Verdict.Lost.lost(LostReason.HOST_OOM)),
                                             Subjects.terminal("pr:7", WaitOutcome.OK),
                                             Subjects.unfinished("checks:abc", none())),
                                     List.of("disk-low"),
                                     Subjects.ENDED,
                                     Subjects.READ)
                         .unwrap();
    }

    @Test
    void roundTrip_isTheSameValue() {
        var original = sample();
        var json = MAPPER.writeAsString(original).unwrap();

        assertThat(MAPPER.readString(json, WaitResult.class).unwrap()).isEqualTo(original);
    }

    @Test
    void wireNames_areSnakeCase_andTimesAreUtcInstants() {
        var json = MAPPER.writeAsString(sample()).unwrap();

        assertThat(json).contains("\"last_read_at\":\"2026-12-02T10:05:00Z\"",
                                  "\"observed_at\":\"2026-12-02T10:05:00Z\"",
                                  "\"artifact_ended_at\":\"2026-12-02T10:04:30Z\"",
                                  "\"started_at\":\"2026-12-02T10:04:30Z\"",
                                  "\"ended_at\":\"2026-12-02T10:05:00Z\"",
                                  "\"verdict\":\"LOST(host-oom)\"",
                                  "\"outcome\":\"lost\"",
                                  "\"code\":14");
        var node = MAPPER.readTree(json).unwrap();
        assertThat(TIME.matcher(node.get("ended_at").asString()).matches()).isTrue();
    }

    @Test
    void aTimeOfDay_failsTheRead() {
        var json = MAPPER.writeAsString(sample()).unwrap().replace("\"ended_at\":\"2026-12-02T10:05:00Z\"", "\"ended_at\":\"10:05\"");

        assertThat(MAPPER.readString(json, WaitResult.class).isFailure()).isTrue();
    }

    @Test
    void anUnknownVerdictName_failsTheRead() {
        var json = MAPPER.writeAsString(sample()).unwrap().replace("LOST(host-oom)", "VANISHED(who-knows)");

        assertThat(MAPPER.readString(json, WaitResult.class).isFailure()).isTrue();
    }
}

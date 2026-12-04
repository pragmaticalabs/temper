package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// D845-846 and D1070: the baseline lives in `grant.json`, so an agent restart loses no kill evidence. The record round-trips
/// through the protocol's one mapper, and the baseline the restarted agent reads is the one that was written.
class BaselineJsonRoundTripTest {
    private static final org.pragmatica.json.JsonMapper MAPPER = ProtocolJson.mapper();

    @Test
    void theBaselineReadsBackEqual(@TempDir Path root) {
        var baseline = WindowFixture.under(root).vmstat(10).root("user.slice", 4, 0).root("temper.slice", 1, 1).queueLocal(2)
                                    .dockerQuiet().reader().baseline().unwrap();

        var json = MAPPER.writeAsString(baseline).unwrap();

        assertThat(MAPPER.readString(json, WindowSample.class).unwrap()).isEqualTo(baseline);
    }

    @Test
    void theNamesOnTheWireAreSnakeCase(@TempDir Path root) {
        var baseline = WindowFixture.under(root).vmstat(10).root("user.slice", 4, 0).queueLocal(2).dockerQuiet().reader().baseline().unwrap();

        var json = MAPPER.writeAsString(baseline).unwrap();

        assertThat(json).contains("\"queue_oom_local\":2").contains("\"oom_kill\":4").contains("\"at\":\"2026-12-03T10:00:00Z\"");
    }
}

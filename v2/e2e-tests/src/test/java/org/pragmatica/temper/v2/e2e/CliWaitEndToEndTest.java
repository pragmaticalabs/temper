package org.pragmatica.temper.v2.e2e;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.adapter.Main;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S5M-ACCEPT (the proof of #214's round 1): `temper wait ticket:<id>` through the process entry the shim `exec`s
/// (`adapter.Main.run`), the production `ControllerClient` over real loopback HTTP, into temperd's real ticket route over a
/// real PostgreSQL, down to the terminal verdict (exit 0 for PASSED) and the `WaitResult` file on disk. No stub stands in
/// for the controller. The ticket is already ingested, so the first poll ends the wait.
class CliWaitEndToEndTest {
    @TempDir
    Path directory;

    private LiveTemperd temperd;

    @BeforeEach
    void launch() throws Exception {
        temperd = LiveTemperd.launch(directory.resolve("terra"));
    }

    @AfterEach
    void close() throws Exception {
        temperd.close();
    }

    @Test
    void wait_ingestedGreenTicket_exitsZeroAndWritesTheWaitResultFile() throws Exception {
        temperd.insertPassedTicket("e2e100000000", "lane-e2e");

        var file = directory.resolve("out/wait-result.json");
        var answer = Main.run(List.of("wait", "ticket:e2e100000000", "--deadline", "1", "--result", file.toString()),
                              Map.of("TEMPER_URL", temperd.url(), "TEMPER_KEY", LiveTemperd.KEY)::get);

        assertThat(answer.code()).as(answer.err()).isZero();

        var result = ProtocolJson.mapper().readString(Files.readString(file), WaitResult.class).unwrap();

        assertThat(result.code()).isZero();
        assertThat(result.outcome()).isEqualTo(WaitOutcome.OK);
        assertThat(result.subjects()).singleElement().satisfies(subject -> {
            assertThat(subject.subject()).isEqualTo("ticket:e2e100000000");
            assertThat(subject.outcome()).isEqualTo(WaitOutcome.OK);
        });
        assertThat(Files.exists(file.resolveSibling("wait-result.json.tmp"))).isFalse();
    }
}

package org.pragmatica.temper.v2.e2e;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.SealedRealRun;
import org.pragmatica.temper.v2.cli.adapter.Main;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;

import static org.assertj.core.api.Assertions.assertThat;

/// C-PARITY (level B), C-ARCHIVE-PRODUCER: `temper show <id>` through the process entry, the production `ControllerClient` over loopback HTTP, into temperd's ticket route over a real
/// PostgreSQL. The ticket's record is NOT built here: it is the record the agent's PRODUCTION seal writes. `SealedRealRun` (the agent's test jar) runs `AgentMain.run`, whose `Sealer.sealer(...)` is the seal the agent's poll loop calls
/// for an ended unit, over a real job's report directory (surefire and failsafe XML as a job writes them), and the test reads `record.json` back. Nothing here calls `ReportFindings` or `RecordBuilder`, so removing the
/// producer call from the `Sealer` turns this test red. The record is then ingested as the controller's row and shown. [guess: the controller's own ingest route (PUT of the record) is covered by temperd's record tests,
/// not repeated here; the row is inserted with the record's hash as the ingest would store it; settle: CTO]
class ShowCarriesTestReportsEndToEndTest {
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

    private static void report(Path workspace, String module, String plugin, String file, String... cases) throws IOException {
        var target = workspace.resolve(module).resolve("target").resolve(plugin + "-reports").resolve("TEST-" + file + ".xml");

        Files.createDirectories(target.getParent());
        Files.writeString(target, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"s\" tests=\"0\">\n" + String.join("\n", cases) + "\n</testsuite>\n");
    }

    private static String ok(String classname, String name) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"/>";
    }

    private static String failing(String classname, String name, String message) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"><failure message=\"" + message + "\" type=\"t\">" + message + "</failure></testcase>";
    }

    /// The record the production seal made of a run whose workspace holds two surefire modules and one failsafe module.
    private TicketRecord sealedRecordOfARealRun() throws IOException {
        return SealedRealRun.record(Files.createDirectories(directory.resolve("host")), Files.createDirectories(directory.resolve("state")), Files.createDirectories(directory.resolve("hostRoot")), workspace -> {
            try {
                report(workspace, "m-a", "surefire", "ATest", ok("p.ATest", "one"), ok("p.ATest", "two"), "<testcase name=\"three\" classname=\"p.ATest\"><skipped/></testcase>");
                report(workspace, "m-b", "surefire", "BTest", ok("p.BTest", "fine"), failing("p.BTest", "breaks", "expected 4 but was 5"));
                report(workspace, "m-c", "failsafe", "CIT", ok("p.CIT", "wired"));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    @Test
    void show_aTicketSealedFromARealRunsReports_printsPerModuleCountsAndTheFailuresClassMethodAndMessage() throws Exception {
        temperd.insertTicket(SealedRealRun.ID, "lane-e2e", sealedRecordOfARealRun());

        var answer = Main.run(List.of("show", SealedRealRun.ID), Map.of("TEMPER_URL", temperd.url(), "TEMPER_KEY", LiveTemperd.KEY)::get);

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).contains("m-a", "m-b").contains("p.BTest", "breaks", "expected 4 but was 5");
        assertThat(answer.out().replaceAll("\\s", "")).contains("\"module\":\"m-b\",\"plugin\":\"surefire\",\"testcases\":2,\"failed\":1,\"skipped\":0")
                                                       .contains("\"module\":\"m-a\",\"plugin\":\"surefire\",\"testcases\":3,\"failed\":0,\"skipped\":1")
                                                       .contains("\"module\":\"m-c\",\"plugin\":\"failsafe\",\"testcases\":1,\"failed\":0,\"skipped\":0");
    }
}

package org.pragmatica.temper.v2.e2e;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ReportFindings;
import org.pragmatica.temper.v2.agent.unit.RecordBuilder;
import org.pragmatica.temper.v2.agent.unit.SealFacts;
import org.pragmatica.temper.v2.agent.window.Window;
import org.pragmatica.temper.v2.cli.adapter.Main;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.WindowDeltas;
import org.pragmatica.temper.v2.protocol.record.WindowKills;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import static org.assertj.core.api.Assertions.assertThat;

/// C-PARITY (level B), C-ARCHIVE-PRODUCER: `temper show <id>` through the process entry, the production `ControllerClient` over loopback HTTP, into temperd's ticket route over a real
/// PostgreSQL. The ticket's record is NOT built by hand: it is the record the agent's seal path makes from a real run's report files (`ReportFindings` reading the
/// unit's marker and the workspace's `surefire-reports` and `failsafe-reports`, `RecordBuilder` assembling the record the seal serialises), so a lane reads per-module counts
/// (testcases, failed, skipped) and the failing test's class, method and message without ssh only if the producer put them there. [guess: the seam is `ReportFindings` + `RecordBuilder`,
/// not the whole `Sealer` (its fixture lives in temper-agent's tests); settle: CTO]
class ShowCarriesTestReportsEndToEndTest {
    private static final String ID = "e2e200000000";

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

    /// What a unit leaves for the seal: `<out>/<id>/marker`, and the reports under `<ws>/<id>`; the record comes from the agent's production code over them.
    private static org.pragmatica.temper.v2.protocol.record.TicketRecord sealedRecordOfARealRun(Path work) throws IOException {
        var workspaces = work.resolve("ws");
        var out = work.resolve("out");
        var at = UtcInstant.fromWire("2026-12-03T10:00:00Z");
        var id = TicketId.fromWire(ID);

        Files.createDirectories(out.resolve(ID).resolve("runs"));
        Files.writeString(out.resolve(ID).resolve("marker"), Instant.now().minusSeconds(60).getEpochSecond() + "000000000\n");
        report(workspaces.resolve(ID), "m-a", "surefire", "ATest", ok("p.ATest", "one"), ok("p.ATest", "two"), "<testcase name=\"three\" classname=\"p.ATest\"><skipped/></testcase>");
        report(workspaces.resolve(ID), "m-b", "surefire", "BTest", ok("p.BTest", "fine"), failing("p.BTest", "breaks", "expected 4 but was 5"));
        var findings = ReportFindings.reportFindings(workspaces, out).findings(id, Option.none()).unwrap();

        return RecordBuilder.recordBuilder(id, "h1", 1, "v1", at, Option.none(), false)
                            .record(SealFacts.sealFacts(Exit.Exited.exited(0), Option.some(at), Option.some(at), Window.window(WindowKills.NONE, WindowDeltas.quiet())), findings, Option.none())
                            .unwrap();
    }

    @Test
    void show_aTicketSealedFromARealRunsReports_printsPerModuleCountsAndTheFailuresClassMethodAndMessage() throws Exception {
        temperd.insertTicket(ID, "lane-e2e", sealedRecordOfARealRun(directory.resolve("work")));

        var answer = Main.run(List.of("show", ID), Map.of("TEMPER_URL", temperd.url(), "TEMPER_KEY", LiveTemperd.KEY)::get);

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(answer.out()).contains("m-a", "m-b").contains("p.BTest", "breaks", "expected 4 but was 5");
        assertThat(answer.out().replaceAll("\\s", "")).contains("\"module\":\"m-b\",\"plugin\":\"surefire\",\"testcases\":2,\"failed\":1,\"skipped\":0")
                                                       .contains("\"module\":\"m-a\",\"plugin\":\"surefire\",\"testcases\":3,\"failed\":0,\"skipped\":1");
    }
}

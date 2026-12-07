package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// C-PARITY (level B): the test reports a lane needs without ssh, read from the SEALED record the production wiring writes (the real seal of
/// `AgentSeams.production().findings()`): per module and plugin the testcase, failed and skipped counts, and each failure's class, method
/// and message. Two modules: `m-a` passes (one skipped), `m-b` fails once. The record's JSON is read as a tree, so the pin names the wire.
class TestReportsReachTheSealedRecordTest {
    private static Spec mutate() {
        return Spec.spec("pragmaticalabs/temper", StartPathFixture.HEAD, JobKind.MUTATE, List.of("compile"), List.of(), List.of(), Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.some(3600)).unwrap();
    }

    private static String failing(String classname, String name, String message) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"><failure message=\"" + message + "\" type=\"org.opentest4j.AssertionFailedError\">"
               + "org.opentest4j.AssertionFailedError: " + message + "\n\tat " + classname + "." + name + "(B.java:1)</failure></testcase>";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> summaryOf(Path sealed) throws IOException {
        var record = (Map<String, Object>) BookStores.MAPPER.readString(Files.readString(sealed), Map.class).unwrap();

        return (Map<String, Object>) record.get("summary");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSealedRecordCarriesPerModuleCountsAndEachFailuresClassMethodAndMessage(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(StartPathFixture.ID.value());

        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        var workspace = wiring.state().resolve("ws").resolve(StartPathFixture.ID.value());

        ReportFixture.report(workspace, "m-a", "surefire", "ATest", 3, ReportFixture.ok("p.ATest", "one"), ReportFixture.ok("p.ATest", "two"), ReportFixture.skipped("p.ATest", "three"));
        ReportFixture.report(workspace, "m-b", "surefire", "BTest", 2, ReportFixture.ok("p.BTest", "fine"), failing("p.BTest", "breaks", "expected 4 but was 5"));
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));

        loop.pollOnce().unwrap();
        var summary = summaryOf(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.SEALED));
        var modules = (List<Map<String, Object>>) summary.get("modules");
        var details = (List<Map<String, Object>>) summary.get("failure_details");

        assertThat(modules).as("per-module rows").containsExactly(Map.of("module", "m-a", "plugin", "surefire", "testcases", 3, "failed", 0, "skipped", 1),
                                                                   Map.of("module", "m-b", "plugin", "surefire", "testcases", 2, "failed", 1, "skipped", 0));
        assertThat(details).as("the failing test's class, method and message").containsExactly(Map.of("class_name", "p.BTest", "method", "breaks", "message", "expected 4 but was 5"));
    }
}

package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;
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

    /// Seals a ticket whose run left `reports` in its workspace, through the production wiring, and gives the ticket's directory.
    private static Path sealedTicket(Path root, Path state, Path hostRoot, Consumer<Path> reports) throws IOException {
        var host = SealFixture.of(root, UnitShowFixture.ended("success", "exited", 0));
        var wiring = new ProductionWiringFixture(state, host.runner(), host.root(), AgentSeams.production().findings());
        var sent = new ArrayList<PollBody>();

        wiring.started(StartPathFixture.ID, host.windows().baseline().unwrap());
        Files.writeString(wiring.ticket(StartPathFixture.ID).resolve(BookPaths.ACCEPT),
                          BookStores.acceptText(AcceptRecord.acceptRecord(StartPathFixture.ID, 7, ProductionWiringFixture.B).withSpec(mutate())).unwrap());
        var out = wiring.state().resolve("out").resolve(StartPathFixture.ID.value());

        ReportFixture.text(out.resolve("runs").resolve("1").resolve("exit"), "0\n");
        ReportFixture.text(out.resolve("marker"), Instant.now().minus(Duration.ofMinutes(1)).getEpochSecond() + "000000000\n");
        reports.accept(wiring.state().resolve("ws").resolve(StartPathFixture.ID.value()));
        var loop = wiring.loopSending(WiredFixture.quiet(hostRoot), sent, ProductionWiringFixture.running(List.of(StartPathFixture.ID)), ProductionWiringFixture.running(List.of(StartPathFixture.ID)));

        loop.pollOnce().unwrap();

        return wiring.ticket(StartPathFixture.ID);
    }

    private static Map<String, Object> sealedSummary(Path root, Path state, Path hostRoot, Consumer<Path> reports) throws IOException {
        return summaryOf(sealedTicket(root, state, hostRoot, reports).resolve(BookPaths.SEALED));
    }

    private static Map<String, Object> row(String module, String plugin, int testcases, int failed, int skipped) {
        return Map.of("module", module, "plugin", plugin, "testcases", testcases, "failed", failed, "skipped", skipped);
    }

    /// The `tests=` attribute says 0 where the file has three `<testcase>` elements (an `@Nested` shape) and 5 where it has two: a row is the elements.
    /// A module with only failsafe reports and one with both plugins are rows of their own plugin.
    @Test
    @SuppressWarnings("unchecked")
    void theSealedRecordCarriesPerModuleCountsOfTheElementsAndEachFailuresClassMethodAndMessage(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var summary = sealedSummary(root, state, hostRoot, workspace -> {
            ReportFixture.report(workspace, "m-a", "surefire", "ATest", 0, ReportFixture.ok("p.ATest", "one"), ReportFixture.ok("p.ATest", "two"), ReportFixture.skipped("p.ATest", "three"));
            ReportFixture.report(workspace, "m-b", "surefire", "BTest", 5, ReportFixture.ok("p.BTest", "fine"), failing("p.BTest", "breaks", "expected 4 but was 5"));
            ReportFixture.report(workspace, "m-c", "failsafe", "CIT", 9, ReportFixture.ok("p.CIT", "one"), ReportFixture.skipped("p.CIT", "two"));
            ReportFixture.report(workspace, "m-d", "surefire", "DTest", 1, ReportFixture.ok("p.DTest", "unit"));
            ReportFixture.report(workspace, "m-d", "failsafe", "DIT", 0, ReportFixture.ok("p.DIT", "one"), failing("p.DIT", "wired", "no route"), ReportFixture.ok("p.DIT", "three"));
        });
        var modules = (List<Map<String, Object>>) summary.get("modules");
        var details = (List<Map<String, Object>>) summary.get("failure_details");

        assertThat(modules).as("per-module rows").containsExactly(row("m-a", "surefire", 3, 0, 1),
                                                                   row("m-b", "surefire", 2, 1, 0),
                                                                   row("m-c", "failsafe", 2, 0, 1),
                                                                   row("m-d", "failsafe", 3, 1, 0),
                                                                   row("m-d", "surefire", 1, 0, 0));
        assertThat(details).as("each failing test's class, method and message")
                           .containsExactly(Map.of("class_name", "p.BTest", "method", "breaks", "message", "expected 4 but was 5"),
                                            Map.of("class_name", "p.DIT", "method", "wired", "message", "no route"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aMalformedReportIsAnUnreadableRowNamingItNotAZero(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var summary = sealedSummary(root, state, hostRoot, workspace -> {
            ReportFixture.report(workspace, "m-a", "surefire", "ATest", 1, ReportFixture.ok("p.ATest", "one"));
            ReportFixture.text(workspace.resolve("m-b/target/surefire-reports/TEST-Cut.xml"), "<testsuite tests=\"2\"><testcase name=\"a\" classname=\"p.C\"/>");
        });
        var modules = (List<Map<String, Object>>) summary.get("modules");

        assertThat(modules).as("one error row, named by its file").hasSize(1);
        assertThat(modules.getFirst().get("module").toString()).endsWith("TEST-Cut.xml");
        assertThat(modules.getFirst()).containsEntry("plugin", "unreadable").containsEntry("testcases", 0);
    }

    /// 53 failing tests: the record names the first 50 with their class, method and message, says that 3 more are in the archive's reports.xml, and reports.xml holds every one of the 53.
    @Test
    void failuresBeyondTheRecordsDetailsAreSaidToBeInTheArchiveAndAreThere(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var cases = java.util.stream.IntStream.range(0, 53).mapToObj(i -> failing("p.ManyTest", String.format("t%02d", i), "boom " + i)).toArray(String[]::new);
        var ticket = sealedTicket(root, state, hostRoot, workspace -> ReportFixture.report(workspace, "m-a", "surefire", "ManyTest", 53, cases));
        var summary = summaryOf(ticket.resolve(BookPaths.SEALED));
        var reports = new String(ArchiveSealTest.Tar.members(Files.readAllBytes(ticket.resolve(UploadPaths.ARCHIVE))).get("reports.xml"), java.nio.charset.StandardCharsets.UTF_8);

        assertThat((List<?>) summary.get("failure_details")).as("details in the record").hasSize(50);
        assertThat(summary).as("the rest are said to be in the archive").containsEntry("failures_in_archive", 3);
        assertThat(reports).as("every failing test's class, method and message is in reports.xml").contains("p.ManyTest", "t52", "boom 52", "t50", "boom 50");
    }

    /// C-V279-R2 item 2: a report larger than the archive's room (the tar is cut at `ArchiveTars.ARCHIVE_LIMIT`, 15 MiB) whose LAST testcase fails. The failure's class, method and message are in the record (read before the cut, never from the tar),
    /// the summary says how many bytes of `reports.xml` the cut took (`reports_cut_bytes`), and a failing report that sorts after the large one is still in `reports.xml` (failing reports are written first, so the cut takes passing ones).
    @Test
    @SuppressWarnings("unchecked")
    void aFailingTestIsNeverLostToTheArchivesCutAndTheSummaryNamesTheCut(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var padding = "x".repeat(1 << 20);
        var big = new String[17];

        for (var i = 0; i < 16; i++) {
            big[i] = "<testcase name=\"pad" + i + "\" classname=\"p.BigTest\"><system-out>" + padding + "</system-out></testcase>";
        }
        big[16] = failing("p.BigTest", "last", "the last testcase fails");
        var ticket = sealedTicket(root, state, hostRoot, workspace -> {
            ReportFixture.report(workspace, "m-a-big", "surefire", "BigTest", 17, big);
            ReportFixture.report(workspace, "m-z-small", "surefire", "SmallTest", 1, failing("p.SmallTest", "late", "sorts after the big report"));
        });
        var summary = summaryOf(ticket.resolve(BookPaths.SEALED));
        var details = (List<Map<String, Object>>) summary.get("failure_details");
        var reports = new String(ArchiveSealTest.Tar.members(Files.readAllBytes(ticket.resolve(UploadPaths.ARCHIVE))).get("reports.xml"), java.nio.charset.StandardCharsets.UTF_8);

        assertThat(details).as("the failures' class, method and message, read before the cut").extracting(detail -> detail.get("class_name") + "#" + detail.get("method") + ": " + detail.get("message"))
                           .containsExactlyInAnyOrder("p.BigTest#last: the last testcase fails", "p.SmallTest#late: sorts after the big report");
        assertThat(((Number) summary.getOrDefault("reports_cut_bytes", 0)).longValue()).as("the summary carries the cut").isPositive();
        assertThat(reports).as("a failing report is kept whole whatever its path").contains("sorts after the big report");
    }
}

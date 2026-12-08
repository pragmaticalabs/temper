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
    private static String failing(String classname, String name, String message) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"><failure message=\"" + message + "\" type=\"org.opentest4j.AssertionFailedError\">"
               + "org.opentest4j.AssertionFailedError: " + message + "\n\tat " + classname + "." + name + "(B.java:1)</failure></testcase>";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> summaryOf(Path sealed) throws IOException {
        var record = (Map<String, Object>) BookStores.MAPPER.readString(Files.readString(sealed), Map.class).unwrap();

        return (Map<String, Object>) record.get("summary");
    }

    private static Path sealedTicket(Path root, Path state, Path hostRoot, Consumer<Path> reports) throws IOException {
        return SealedRealRun.ticket(root, state, hostRoot, reports);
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

    /// 53 failing tests: the record names the first 50 with their class, method and message, the total 53 and that 3 more are not shown, and reports.xml (no cut here) holds every one of the 53.
    @Test
    void failuresBeyondTheRecordsDetailsAreCountedAsNotShownAndAreInAnUncutArchive(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var cases = java.util.stream.IntStream.range(0, 53).mapToObj(i -> failing("p.ManyTest", String.format("t%02d", i), "boom " + i)).toArray(String[]::new);
        var ticket = sealedTicket(root, state, hostRoot, workspace -> ReportFixture.report(workspace, "m-a", "surefire", "ManyTest", 53, cases));
        var summary = summaryOf(ticket.resolve(BookPaths.SEALED));
        var reports = new String(ArchiveSealTest.Tar.members(Files.readAllBytes(ticket.resolve(UploadPaths.ARCHIVE))).get("reports.xml"), java.nio.charset.StandardCharsets.UTF_8);

        assertThat((List<?>) summary.get("failure_details")).as("details in the record").hasSize(50);
        assertThat(summary).as("the total and the not-shown marker").containsEntry("failures_total", 53).containsEntry("failures_not_shown", 3);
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

    /// C-V279-R3: 60 failing tests in ONE report larger than the archive's room, every failure after the padding, so the cut takes them from `reports.xml`. The record still carries the exact total (`failures_total`, 60, from the tally
    /// read before the cut), the class, method and message of the first K (`Summary.MAX_FAILURES`), and the explicit marker `failures_not_shown` = 60 - K: a reader tells a cut from a pass by the record alone.
    @Test
    @SuppressWarnings("unchecked")
    void sixtyFailuresInOneReportPastTheCutCarryTheExactTotalTheFirstDetailsAndHowManyAreNotShown(@TempDir Path root, @TempDir Path state, @TempDir Path hostRoot) throws IOException {
        var shown = org.pragmatica.temper.v2.protocol.record.Summary.MAX_FAILURES;
        var padding = "x".repeat(1 << 20);
        var cases = new ArrayList<String>();

        for (var i = 0; i < 17; i++) {
            cases.add("<testcase name=\"pad" + i + "\" classname=\"p.HugeTest\"><system-out>" + padding + "</system-out></testcase>");
        }
        for (var i = 0; i < 60; i++) {
            cases.add(failing("p.HugeTest", String.format("t%02d", i), "boom " + i));
        }
        var ticket = sealedTicket(root, state, hostRoot, workspace -> ReportFixture.report(workspace, "m-huge", "surefire", "HugeTest", cases.size(), cases.toArray(String[]::new)));
        var summary = summaryOf(ticket.resolve(BookPaths.SEALED));
        var details = (List<Map<String, Object>>) summary.get("failure_details");
        var expected = java.util.stream.IntStream.range(0, shown).mapToObj(i -> String.format("p.HugeTest#t%02d: boom %d", i, i)).toList();

        assertThat(((Number) summary.getOrDefault("reports_cut_bytes", 0)).longValue()).as("the report was cut from the archive").isPositive();
        assertThat(details).as("the first K failures' class, method and message").extracting(detail -> detail.get("class_name") + "#" + detail.get("method") + ": " + detail.get("message"))
                           .containsExactlyElementsOf(expected);
        assertThat(summary.get("failures_total")).as("the exact total of failing tests").isEqualTo(60);
        assertThat(summary.get("failures_not_shown")).as("the marker: N more failures not shown").isEqualTo(60 - shown);
    }
}

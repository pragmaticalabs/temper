package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.adapter.FakeController.Reply;

import static org.assertj.core.api.Assertions.assertThat;

/// #583: what the failed test classes printed is read with one command, also when the log was cut, and the command is named where a failed run is read.
class FailedReportsTest {
    private static final String ID = "t10000000000";
    private static final String FAILED_ONE = "<testsuite name=\"a.ATest\">\n<failure message=\"boom\"/>\n<system-out>before the cut</system-out>\n</testsuite>";
    private static final String FAILED_TWO = "<testsuite name=\"b.BIT\"><error type=\"x\"/></testsuite>";
    private static final String PASSED = "<testsuite name=\"c.CTest\"><system-out>quiet</system-out></testsuite>";
    private static final String DOCUMENT = "<reports>\n" + entry("a/TEST-a.ATest.xml", FAILED_ONE) + entry("b/TEST-b.BIT.xml", FAILED_TWO) + entry("c/TEST-c.CTest.xml", PASSED);

    @TempDir
    private Path home;

    private static String entry(String path, String report) {
        return "<report path=\"" + path + "\">\n" + report + "\n</report>\n";
    }

    private Cli.Answer run(String route, Reply reply, String... args) throws Exception {
        try (var controller = FakeController.serving(route, _ -> reply)) {
            var environment = ControllerFiles.environment(home, controller.url(), "k");

            return Main.run(List.of(args), environment::get);
        }
    }

    private Cli.Answer failed(Reply reply) throws Exception {
        return run("/api/v1/tickets/" + ID + "/reports", reply, "log", ID, "--failed");
    }

    @Test
    void failed_printsEachFailedReportWholeAndNoPassingOne() throws Exception {
        var answer = failed(Reply.ok(DOCUMENT + "</reports>\n"));

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEqualTo("=== a/TEST-a.ATest.xml\n" + FAILED_ONE + "\n=== b/TEST-b.BIT.xml\n" + FAILED_TWO + "\n");
        assertThat(answer.err()).isEmpty();
    }

    /// The archive's bound cuts the document at its end: the last report is printed as far as it goes, and the reader is told.
    @Test
    void failed_onACutDocument_printsWhatIsThereAndSaysItWasCut() throws Exception {
        var answer = failed(Reply.ok("<reports>\n" + entry("a/TEST-a.ATest.xml", FAILED_ONE) + "<report path=\"b/TEST-b.BIT.xml\">\n<testsuite><failure>half"));

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).endsWith("=== b/TEST-b.BIT.xml\n<testsuite><failure>half\n");
        assertThat(answer.err()).contains("were cut");
    }

    @Test
    void failed_withNoFailedReport_printsNothingAndSaysSo() throws Exception {
        for (var document : List.of("", "<reports>\n</reports>\n", "<reports>\n" + entry("c/TEST-c.CTest.xml", PASSED) + "</reports>\n")) {
            var answer = failed(Reply.ok(document));

            assertThat(answer.code()).as(document).isZero();
            assertThat(answer.out()).as(document).isEmpty();
            assertThat(answer.err()).as(document).contains("no failed test report").doesNotContain("were cut");
        }
    }

    /// A report the agent kept only the ends of failed, whether or not the failure itself is in them; a dump is printed as it was written.
    @Test
    void failed_printsACutReportAndTheDumps() throws Exception {
        var answer = failed(Reply.ok("<reports>\n<report path=\"a/TEST-a.ATest.xml\" cut=\"7\">\nstart\n[7 bytes left out]\nend\n</report>\n"
                                     + "<dump path=\"a/x.dump\">\n&quot;main&quot; Foo.&lt;init> &amp;lt;\n</dump>\n" + entry("c/TEST-c.CTest.xml", PASSED) + "</reports>\n"));

        assertThat(answer.out()).isEqualTo("=== a/TEST-a.ATest.xml\nstart\n[7 bytes left out]\nend\n=== a/x.dump\n\"main\" Foo.<init> &lt;\n");
        assertThat(answer.err()).isEmpty();
    }

    /// An older controller answers the unknown route with the ticket list: that is not a run without failures.
    @Test
    void failed_onAnAnswerThatIsNoReports_saysTheControllerHasNoRoute() throws Exception {
        for (var body : List.of("[{\"id\":\"" + ID + "\"}]", "<html></html>")) {
            var answer = failed(Reply.ok(body));

            assertThat(answer.code()).as(body).isEqualTo(32);
            assertThat(answer.out()).as(body).isEmpty();
            assertThat(answer.err()).as(body).contains("the controller has no reports route").doesNotContain("no failed test report");
        }
    }

    @Test
    void failed_printsControlCharactersAsTheirCode() throws Exception {
        var answer = failed(Reply.ok("<reports>\n" + entry("a/TEST-a.ATest.xml", "<failure/>\ta\u001b[2Jb\rc\u009bd") + "</reports>\n"));

        assertThat(answer.out()).isEqualTo("=== a/TEST-a.ATest.xml\n<failure/>\ta\\u001b[2Jb\\u000dc\\u009bd\n");
    }

    @Test
    void failed_onARefusedRead_saysTheControllersReason() throws Exception {
        var answer = failed(new Reply(409, "{\"status\":409,\"detail\":\"not-ingested(RUNNING)\"}"));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("not-ingested(RUNNING)");
    }

    @Test
    void failedWithTail_isUsageNamingBoth() throws Exception {
        var answer = run("/api/v1/tickets/", Reply.ok(DOCUMENT), "log", ID, "--failed", "--tail", "5");

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("--failed").contains("--tail").contains("combined");
    }

    private Cli.Answer waited(String verdict, String answered, String more) throws Exception {
        return run("/api/v1/tickets/",
                   Reply.ok("{\"id\":\"" + answered + "\",\"state\":\"SEALED\",\"verdict\":\"" + verdict + "\"" + more + "}"),
                   "wait", "ticket:" + ID, "--deadline", "1", "--result", home.resolve("r.json").toString());
    }

    @Test
    void waitOnAFailedTest_namesTheCommand() throws Exception {
        assertThat(waited("FAILED(tests)", ID, "").out()).contains("ticket:" + ID + " failed tests: temper log " + ID + " --failed\n");
    }

    @Test
    void waitOnAnyOtherEnd_namesNoCommand() throws Exception {
        for (var verdict : List.of("PASSED", "FAILED(rc)", "LOST(host-oom)")) {
            assertThat(waited(verdict, ID, "").out()).as(verdict).startsWith("wait ").doesNotContain("--failed");
        }
    }

    /// The re-book is the run that failed, so its reports are the ones to read.
    @Test
    void waitOnAFailedRebook_namesTheRebooksId() throws Exception {
        assertThat(waited("FAILED(tests)", "t20000000000", ",\"original\":\"" + ID + "\",\"rebooked_as\":\"t20000000000\"").out()).contains("temper log t20000000000 --failed");
    }

    private Cli.Answer brief(int failures, String cutMember) throws Exception {
        return run("/api/v1/tickets/",
                   Reply.ok("{\"id\":\"" + ID + "\",\"state\":\"SEALED\",\"verdict\":\"FAILED(tests)\",\"record\":{\"summary\":{\"failures_total\":" + failures
                            + "},\"archive\":{\"sha256\":\"ab\",\"size\":9,\"cuts\":[{\"member\":\"" + cutMember + "\",\"bytes\":7}]}}}"),
                   "show", ID, "--brief");
    }

    @Test
    void briefOfAFailedRunWithACutLog_namesTheCommand() throws Exception {
        assertThat(brief(1, "log").out()).endsWith(" | log cut, read temper log " + ID + " --failed\n");
    }

    @Test
    void briefOfARunWithoutBoth_namesNoCommand() throws Exception {
        assertThat(brief(0, "log").out()).startsWith(ID).doesNotContain("--failed");
        assertThat(brief(1, "reports.xml").out()).startsWith(ID).doesNotContain("--failed");
    }
}

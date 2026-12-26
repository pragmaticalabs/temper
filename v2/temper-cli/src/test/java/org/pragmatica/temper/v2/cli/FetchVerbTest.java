package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Result;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper fetch`: report files at their paths, nothing outside the directory, nothing overwritten, nothing shortened.
class FetchVerbTest {
    private static final String A = "m/target/surefire-reports/TEST-a.ATest.xml";
    private static final String B = "m/target/failsafe-reports/TEST-b.BIT.xml";
    private static final String SUITE = "\n<testsuite><system-out><![CDATA[<report path=\"x\">é\n</report>]]></system-out></testsuite>\n";

    @TempDir
    Path base;

    private Path out() {
        return base.resolve("out");
    }

    private Cli.Answer fetch(String document) {
        return fetch(ReportsEnv.ticket(""), document);
    }

    private Cli.Answer fetch(String ticket, String document) {
        return Cli.run(List.of("fetch", "t10000000000", out().toString()),
                       Result.success(ReportsEnv.env(ticket, document, new ArrayList<>())));
    }

    private static String report(String path, String content) {
        return "<report path=\"" + path + "\">\n" + content + "\n</report>\n";
    }

    private static String document(String... entries) {
        return "<reports>\n" + String.join("", entries) + "</reports>\n";
    }

    @Test
    void reportsAreWrittenAtTheirPaths_asTheyStood() throws IOException {
        var answer = fetch(document(report(A, SUITE),
                                    "<dump path=\"m/x.dumpstream\">\ntext\n</dump>\n",
                                    report(B, "<testsuite></testsuite>")));

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).startsWith("2 report files");
        assertThat(Files.readString(out().resolve(A))).isEqualTo(SUITE);
        assertThat(Files.readString(out().resolve(B))).isEqualTo("<testsuite></testsuite>");
        assertThat(out().resolve("m/x.dumpstream")).doesNotExist();
    }

    @Test
    void aPathLeavingTheDirectory_writesNothingAtAll() {
        for (var path : List.of("../TEST-x.xml", "m/../../TEST-x.xml", base.resolve("TEST-x.xml").toString())) {
            var answer = fetch(document(report(A, SUITE), report(path, SUITE)));

            assertThat(answer.code()).as(path).isEqualTo(32);
            assertThat(out().resolve(A)).as(path).doesNotExist();
            assertThat(base.resolve("TEST-x.xml")).as(path).doesNotExist();
        }
    }

    @Test
    void aLinkInTheDirectory_doesNotCarryAFileOut() throws IOException {
        var elsewhere = Files.createDirectory(base.resolve("elsewhere"));

        Files.createDirectory(out());
        Files.createSymbolicLink(out().resolve("m"), elsewhere);

        var answer = fetch(document(report(A, SUITE)));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(elsewhere).isEmptyDirectory();
    }

    @Test
    void aDirectoryHoldingReports_isRefused_andLeftAsItWas() throws IOException {
        var old = out().resolve("deep/TEST-old.xml");

        Files.createDirectories(old.getParent());
        Files.writeString(old, "mine");

        var answer = fetch(document(report(A, SUITE)));

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("already holds");
        assertThat(out().resolve(A)).doesNotExist();
        assertThat(Files.readString(old)).isEqualTo("mine");
    }

    @Test
    void aShortenedOrUnfinishedReport_isNamedAndNotWritten() {
        var shortened = "<report path=\"" + B + "\" cut=\"9\">\n<testsuite>\n[9 bytes left out]\n</testsuite>\n</report>\n";
        var answer = fetch("<reports>\n" + report(A, SUITE) + shortened + "<report path=\"c/TEST-c.xml\">\n<testsu");

        assertThat(answer.code()).isEqualTo(15);
        assertThat(answer.err()).contains(B, "c/TEST-c.xml");
        assertThat(out().resolve(A)).exists();
        assertThat(out().resolve(B)).doesNotExist();
        assertThat(out().resolve("c/TEST-c.xml")).doesNotExist();
    }

    @Test
    void aCutNamedByTheRecord_ends15_thoughEveryEntryIsWhole() {
        var ticket = ReportsEnv.ticket(",\"cuts\":[{\"member\":\"reports.xml\",\"bytes\":34}]");
        var answer = fetch(ticket, document(report(A, SUITE)));

        assertThat(answer.code()).isEqualTo(15);
        assertThat(answer.err()).contains("34 bytes");
        assertThat(out().resolve(A)).exists();
    }

    @Test
    void aPathLeftTwice_keepsBoth() throws IOException {
        var answer = fetch(document(report(A, "<testsuite>1</testsuite>"), report(A, "<testsuite>2</testsuite>")));

        assertThat(answer.code()).isZero();
        assertThat(Files.readString(out().resolve(A))).isEqualTo("<testsuite>1</testsuite>");
        assertThat(Files.readString(out().resolve("again-2/" + A))).isEqualTo("<testsuite>2</testsuite>");
    }
}

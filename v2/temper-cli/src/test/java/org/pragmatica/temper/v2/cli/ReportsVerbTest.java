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

/// `temper reports`: the document as served, and a cut one never taken for whole.
class ReportsVerbTest {
    private static final String DOCUMENT = "<reports>\n<report path=\"m/target/surefire-reports/TEST-a.ATest.xml\">\n<testsuite>é</testsuite>\n</report>\n</reports>\n";

    private final List<String> asked = new ArrayList<>();

    @TempDir
    Path dir;

    private Cli.Answer run(String ticket, String... args) {
        return Cli.run(List.of(args), Result.success(ReportsEnv.env(ticket, DOCUMENT, asked)));
    }

    @Test
    void anUncutDocument_isPrintedAsServed() {
        var answer = run(ReportsEnv.ticket(""), "reports", "t10000000000");

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEqualTo(DOCUMENT);
        assertThat(answer.err()).isEmpty();
        assertThat(asked).containsExactly("show t10000000000", "reports t10000000000");
    }

    @Test
    void out_writesTheFile_andPrintsNothing() throws IOException {
        var file = dir.resolve("reports.xml");
        var answer = run(ReportsEnv.ticket(""), "reports", "t10000000000", "--out", file.toString());

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo(DOCUMENT);
    }

    @Test
    void out_neverOverwritesAFile() throws IOException {
        var file = Files.writeString(dir.resolve("reports.xml"), "mine");
        var answer = run(ReportsEnv.ticket(""), "reports", "t10000000000", "--out", file.toString());

        assertThat(answer.code()).isEqualTo(30);
        assertThat(Files.readString(file)).isEqualTo("mine");
    }

    @Test
    void aCutDocument_isDelivered_saysTheMissingBytes_andEnds15() {
        var ticket = ReportsEnv.ticket(",\"cuts\":[{\"member\":\"log\",\"bytes\":5},{\"member\":\"reports.xml\",\"bytes\":700},{\"member\":\"reports.xml\",\"bytes\":34}]");
        var answer = run(ticket, "reports", "t10000000000");

        assertThat(answer.code()).isEqualTo(15);
        assertThat(answer.out()).isEqualTo(DOCUMENT);
        assertThat(answer.err()).contains("reports.xml was cut", "734 bytes");
    }

    @Test
    void aCutOfTheLogAlone_leavesTheReportsWhole() {
        var answer = run(ReportsEnv.ticket(",\"cuts\":[{\"member\":\"log\",\"bytes\":5}]"), "reports", "t10000000000");

        assertThat(answer.code()).isZero();
        assertThat(answer.err()).isEmpty();
    }

    @Test
    void anAnswerWithNoArchive_isNotCalledWhole() {
        var answer = run("{\"id\":\"t10000000000\",\"record\":null}", "reports", "t10000000000");

        assertThat(answer.code()).isEqualTo(15);
        assertThat(answer.err()).contains("cannot tell");
    }

    @Test
    void aRebookedTicket_isReadAsItsRebook_andSaysSo() {
        var ticket = ReportsEnv.ticket("").replace("\"id\":\"t10000000000\"", "\"id\":\"t20000000000\",\"original\":\"t10000000000\"");
        var answer = run(ticket, "reports", "t10000000000");

        assertThat(asked).containsExactly("show t10000000000", "reports t20000000000");
        assertThat(answer.err()).contains("re-booked as t20000000000");
    }
}

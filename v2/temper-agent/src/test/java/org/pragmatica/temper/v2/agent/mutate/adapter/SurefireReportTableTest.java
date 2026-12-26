package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.mutate.OwnRun;

import static org.assertj.core.api.Assertions.assertThat;

/// #622: what the mutate program's report reader answers over small reports, the values written out by hand: they are what the
/// document-tree parser answered (not namespace-aware: names are compared as written), and the stream reader keeps them.
class SurefireReportTableTest {
    @TempDir
    Path workspace;

    private org.pragmatica.lang.Result<OwnRun> read(byte[] report) throws Exception {
        var dir = Files.createDirectories(workspace.resolve("target/surefire-reports"));
        Files.write(dir.resolve("TEST-x.xml"), report);
        return SurefireReports.surefireReports(workspace).collect(0);
    }

    private OwnRun run(String report) throws Exception {
        return read(report.getBytes(StandardCharsets.UTF_8)).unwrap();
    }

    private void expect(String report, Map<String, Integer> cases, String... failures) throws Exception {
        var run = run(report);

        assertThat(run.testcasesByClass()).as(report).isEqualTo(cases);
        assertThat(run.failures()).as(report).containsExactly(failures);
    }

    private static String suite(String body) {
        return "<testsuite>" + body + "</testsuite>";
    }

    @Test
    void failureAndErrorCountOnlyAsDirectChildren() throws Exception {
        expect(suite("<testcase classname=\"A\" name=\"f\"><failure/></testcase>"
                     + "<testcase classname=\"A\" name=\"e\"><error/></testcase>"
                     + "<testcase classname=\"A\" name=\"s\"><skipped/></testcase>"
                     + "<testcase classname=\"A\" name=\"deep\"><properties><failure/></properties></testcase>"
                     + "<failure/><testcase classname=\"A\" name=\"after\"/>"),
               Map.of("A", 5),
               "A#f",
               "A#e");
    }

    @Test
    void aNestedTestcaseIsCounted_andEachTakesOnlyItsOwnChildren_inStartOrder() throws Exception {
        expect(suite("<testcase classname=\"A\" name=\"outer\"><testcase classname=\"B\" name=\"inner\"><error/></testcase>"
                     + "<failure/></testcase>"),
               Map.of("A", 1, "B", 1),
               "A#outer",
               "B#inner");
        expect(suite("<testcase classname=\"A\" name=\"outer\"><testcase classname=\"B\" name=\"inner\"><failure/></testcase></testcase>"),
               Map.of("A", 1, "B", 1),
               "B#inner");
    }

    @Test
    void entitiesAndCharacterReferencesAreExpanded_andWhitespaceNormalised() throws Exception {
        expect(suite("<testcase classname=\"a&lt;b&#x41;&amp;\" name=\"x\ny&#10;z\"><failure/></testcase>"),
               Map.of("a<bA&", 1),
               "a<bA&#x y\nz");
    }

    @Test
    void aMissingAttributeReadsAsEmpty() throws Exception {
        expect(suite("<testcase><failure/></testcase>"), Map.of("", 1), "#");
    }

    @Test
    void namesAreTheNamesAsWritten_prefixesAndDefaultNamespacesIncluded() throws Exception {
        expect(suite("<a:testcase classname=\"A\" name=\"prefixed\"/>"
                     + "<testcase x:classname=\"Wrong\" classname=\"A\" name=\"n\"><x:failure/></testcase>"),
               Map.of("A", 1));
        expect("<testsuite xmlns=\"urn:u\"><testcase classname=\"A\" name=\"n\"><failure/></testcase></testsuite>",
               Map.of("A", 1),
               "A#n");
    }

    @Test
    void aCommentOrCdataIsNotMarkup() throws Exception {
        expect(suite("<!-- <testcase classname=\"C\" name=\"c\"/> --><system-out><![CDATA[<testcase classname=\"D\" name=\"d\"/>]]></system-out>"
                     + "<?pi <testcase/> ?><testcase classname=\"A\" name=\"n\"/>"),
               Map.of("A", 1));
    }

    @Test
    void theDeclaredEncodingIsHonoured() throws Exception {
        var latin = "<?xml version=\"1.0\" encoding=\"ISO-8859-1\"?>" + suite("<testcase classname=\"é\" name=\"n\"/>");
        var wide = "<?xml version=\"1.0\" encoding=\"UTF-16\"?>" + suite("<testcase classname=\"é\" name=\"n\"/>");

        assertThat(read(latin.getBytes(Charset.forName("ISO-8859-1"))).unwrap().testcasesByClass()).isEqualTo(Map.of("é", 1));
        assertThat(read(wide.getBytes(StandardCharsets.UTF_16)).unwrap().testcasesByClass()).isEqualTo(Map.of("é", 1));
    }

    @Test
    void aReportThatIsNotWellFormed_failsTheRead() throws Exception {
        var bad = List.of("",
                          "<testsuite><testcase classname=\"A\" name=\"n\"/>",
                          "<testsuite/><testsuite/>",
                          "<testsuite/>trailing",
                          suite("&nbsp;"),
                          suite("<testcase classname=\"<\" name=\"n\"/>"),
                          suite("<testcase classname=\"A\" classname=\"B\"/>"),
                          "<!DOCTYPE testsuite><testsuite/>");

        for (var report : bad) {
            assertThat(read(report.getBytes(StandardCharsets.UTF_8)).isFailure()).as(report).isTrue();
        }
    }

    /// An attribute value longer than the reader keeps is cut to its start; what would make the report not well-formed still does.
    @Test
    void aVeryLongAttribute_isStillCheckedForWellFormedness() throws Exception {
        var filler = "x".repeat(3 << 20);
        var head = "<testsuite><testcase classname=\"A\" name=\"n\"><failure message=\"" + filler;
        var tail = "\"/></testcase></testsuite>";

        assertThat(run(head + "&#10;&lt;é€\uD83D\uDE00\t" + tail).failures()).containsExactly("A#n");
        for (var bad : List.of("<", "&nbsp;", "&#0;", "&;", "\u0001", "\uFFFF")) {
            assertThat(read((head + bad + filler + tail).getBytes(StandardCharsets.UTF_8)).isFailure()).as("U+%04X %s", (int) bad.charAt(0), bad).isTrue();
        }
        assertThat(read((head + filler).getBytes(StandardCharsets.UTF_8)).isFailure()).as("torn").isTrue();
    }

    @Test
    void aLongAttributeOfAnOrdinaryName_isReadWhole() throws Exception {
        var name = "n".repeat(100_000);

        assertThat(run(suite("<testcase classname=\"A\" name=\"" + name + "\"><failure/></testcase>")).failures()).containsExactly("A#" + name);
    }
}

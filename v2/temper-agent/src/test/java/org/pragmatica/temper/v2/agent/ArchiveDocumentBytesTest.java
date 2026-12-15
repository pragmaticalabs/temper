package org.pragmatica.temper.v2.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ArchiveParts;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-378 (a): streaming the document changed how it is written, not what it is. `Legacy` is the document as `ArchiveParts` built it before (every entry as a `byte[]`, `failingFirst` over `String` copies, one
/// buffer), kept here as the reference; the same fixture goes through both and the bytes are compared. The fixture holds what the format decides: a byte-order mark, a declaration after white space, a file with no
/// declaration, a `>` that no `?` precedes, failures and errors of different sizes, a path that needs escaping, a report `job.sh` kept under `runs/`, and a failure marker that straddles the scan's chunk boundaries.
class ArchiveDocumentBytesTest {
    private static final String ID = "t00000000001";
    private static final int HEAD = 64 << 10;
    private static final int CHUNK = 64 << 10;

    private static Path report(Path root, String module, String name, byte[] bytes) throws IOException {
        var file = root.resolve(module).resolve("target").resolve("surefire-reports").resolve("TEST-" + name + ".xml");

        Files.createDirectories(file.getParent());
        return Files.write(file, bytes);
    }

    private static byte[] text(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /// A report whose `marker` starts at byte `at` of the file (the prefix counted), the rest filler.
    private static byte[] withMarkerAt(int at, String marker) {
        var prefix = text(ReportTreeFixture.DECLARATION + "\n<testsuite>");
        var filler = new byte[at - prefix.length];

        Arrays.fill(filler, (byte) 'x');
        return concat(prefix, filler, text(marker), text("xxxxxxxx</testsuite>\n"));
    }

    private static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();

        for (var part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    /// The reports of the fixture as `(path as the document names it, file)`, workspace first, each tree in path order.
    private record Found(String path, Path file) {}

    private static List<Found> found(Path workspace, Path kept) throws IOException {
        var all = new ArrayList<Found>();

        for (var root : List.of(workspace, kept)) {
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(path -> path.getFileName().toString().startsWith("TEST-") && path.toString().endsWith(".xml")).sorted().forEach(path -> all.add(new Found(pathOf(root, path, root.equals(kept)), path)));
            }
        }
        return all;
    }

    private static String pathOf(Path root, Path file, boolean keptRuns) {
        var relative = root.relativize(file);
        var names = new ArrayList<String>();

        for (var i = keptRuns ? 2 : 0; i < relative.getNameCount(); i++) {
            names.add(relative.getName(i).toString());
        }
        return String.join("/", names);
    }

    /// The document as it was built before streaming (C-ARCHIVE-PRODUCER's original), over the files read whole.
    private static byte[] legacy(List<Found> reports) throws IOException {
        var entries = new ArrayList<byte[]>();

        for (var report : reports) {
            entries.add(Legacy.entryOf(report.path(), Files.readAllBytes(report.file())));
        }
        var out = new ByteArrayOutputStream();

        out.writeBytes(text("<reports>\n"));
        Stream.concat(entries.stream().filter(Legacy::failing).sorted(Comparator.comparingInt(entry -> entry.length)), entries.stream().filter(entry -> !Legacy.failing(entry))).forEach(out::writeBytes);
        out.writeBytes(text("</reports>\n"));
        return out.toByteArray();
    }

    @Test
    void theStreamedDocumentIsTheDocumentTheInMemoryBuildMade(@TempDir Path root) throws IOException {
        var workspace = root.resolve("ws").resolve(ID);
        var run = root.resolve("out").resolve(ID);
        var kept = run.resolve("runs");
        var bom = concat(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, text("  \n" + ReportTreeFixture.DECLARATION + "\n<testsuite><testcase name=\"b\"><failure message=\"m\">text</failure></testcase></testsuite>\n"));

        ReportTreeFixture.run(run);
        report(workspace, "m-a", "A", text(ReportTreeFixture.DECLARATION + "\n<testsuite><testcase name=\"a\"/></testsuite>\n"));
        report(workspace, "m-b", "B", bom);
        report(workspace, "m-c", "C", text("<testsuite><testcase name=\"c\"><error message=\"m\">e</error></testcase></testsuite>"));
        report(workspace, "m-d", "D", text(ReportTreeFixture.DECLARATION + "\n<testsuite><testcase name=\"d\"><failure message=\"m\">" + "longer ".repeat(500) + "</failure></testcase></testsuite>\n"));
        report(workspace, "m&e\"q", "E", text(ReportTreeFixture.DECLARATION + "<testsuite/>\n"));
        report(workspace, "m-f", "F", text("<?xml version=\"1.0\"><testsuite/>\n"));
        report(workspace, "m-g", "G", text("<?xml version=\"1.0\"?>"));
        report(workspace, "m-h", "H", new byte[0]);
        report(workspace, "m-i", "I", withMarkerAt(HEAD - 4, "<failure"));
        report(workspace, "m-j", "J", withMarkerAt(HEAD + CHUNK - 3, "<error"));
        report(workspace, "m-k", "K", withMarkerAt(HEAD + CHUNK * 3, "<error"));
        report(workspace, "m-l", "L", withMarkerAt(HEAD + CHUNK * 3, "<erro"));
        report(kept.resolve("1").resolve("reports"), "m-r", "R", text(ReportTreeFixture.DECLARATION + "\n<testsuite><testcase name=\"r\"><failure message=\"m\">kept</failure></testcase></testsuite>\n"));
        report(kept.resolve("1").resolve("reports"), "m-s", "S", text(ReportTreeFixture.DECLARATION + "\n<testsuite/>\n"));
        var expected = legacy(found(workspace, kept));

        ArchiveParts.written(root.resolve("tickets").resolve(ID), workspace, run).unwrap();
        var streamed = Files.readAllBytes(root.resolve("tickets").resolve(ID).resolve(UploadPaths.REPORTS));

        assertThat(new String(streamed, StandardCharsets.ISO_8859_1)).as("the document, byte for byte").isEqualTo(new String(expected, StandardCharsets.ISO_8859_1));
        assertThat(new String(streamed, StandardCharsets.UTF_8).indexOf("TEST-I.xml")).as("a marker across the head and the first chunk is a failure: the report is among the failing, first").isLessThan(new String(streamed, StandardCharsets.UTF_8).indexOf("TEST-A.xml"));
        assertThat(new String(streamed, StandardCharsets.UTF_8).indexOf("TEST-K.xml")).as("an error after three chunks is a failure").isLessThan(new String(streamed, StandardCharsets.UTF_8).indexOf("TEST-A.xml"));
        assertThat(new String(streamed, StandardCharsets.UTF_8).indexOf("TEST-L.xml")).as("`<erro` is no marker: the report passes").isGreaterThan(new String(streamed, StandardCharsets.UTF_8).indexOf("TEST-A.xml"));
    }

    /// The original entry and failing test of `ArchiveParts`, as they were.
    private static final class Legacy {
        static byte[] entryOf(String path, byte[] xml) {
            var out = new ByteArrayOutputStream();
            var from = afterDeclaration(xml);

            out.writeBytes(("<report path=\"" + path.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;") + "\">\n").getBytes(StandardCharsets.UTF_8));
            out.write(xml, from, xml.length - from);
            out.writeBytes("\n</report>\n".getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        }

        static boolean failing(byte[] entry) {
            var text = new String(entry, StandardCharsets.ISO_8859_1);

            return text.contains("<failure") || text.contains("<error");
        }

        private static boolean space(byte code) {
            return code == ' ' || code == '\t' || code == '\n' || code == 0x0B || code == '\f' || code == '\r';
        }

        private static int afterDeclaration(byte[] xml) {
            var start = xml.length >= 3 && xml[0] == (byte) 0xEF && xml[1] == (byte) 0xBB && xml[2] == (byte) 0xBF ? 3 : 0;
            var open = start;

            while (open < xml.length && space(xml[open])) {
                open++;
            }
            var declaration = "<?xml".getBytes(StandardCharsets.UTF_8);

            if (open + declaration.length > xml.length || !Arrays.equals(xml, open, open + declaration.length, declaration, 0, declaration.length)) {
                return 0;
            }
            var from = open + declaration.length;

            for (var index = from; index < xml.length; index++) {
                if (xml[index] == '>') {
                    return index > from && xml[index - 1] == '?' ? index + 1 : 0;
                }
            }
            return 0;
        }
    }
}

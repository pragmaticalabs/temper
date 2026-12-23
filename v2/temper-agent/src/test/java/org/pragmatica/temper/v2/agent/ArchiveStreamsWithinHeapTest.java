package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.ReportTreeFixture.Spec;
import org.pragmatica.temper.v2.agent.upload.UploadPaths;

import static org.assertj.core.api.Assertions.assertThat;

/// C-378 (a), #378 mechanism 1: the archive's heap does not depend on the size of the reports. The archive runs in a JVM of its own under the heap the test gives it, over a tree of reports far
/// larger than that heap, and must finish with the document correct on the disk (its head and tail, and a size equal to the parts plus the wrapper). With the document built in memory
/// (a list of every report, then one buffer) the same child dies of `OutOfMemoryError`. The last test replays the incident: 3972 files, 253 MiB, the largest 98 MB, under the agent's real heap.
class ArchiveStreamsWithinHeapTest {
    private static final String ID = "t00000000001";
    private static final long MIB = 1L << 20;
    private static final String OPEN = "<reports>\n";
    private static final String CLOSE = "</reports>\n";

    /// The child's outcome: its exit and what it printed.
    private record Ended(int exit, String output) {}

    private static Ended child(String mode, String heap, Path tickets, Path ws, Path out) throws IOException, InterruptedException {
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var process = new ProcessBuilder(java, "-Xmx" + heap, "-cp", System.getProperty("java.class.path"), ArchiveChild.class.getName(),
                                         mode, tickets.toString(), ws.toString(), out.toString(), ID).redirectErrorStream(true).start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor(10, TimeUnit.MINUTES)).as("the child ended").isTrue();
        return new Ended(process.exitValue(), output);
    }

    private static String head(Path file, int bytes) throws IOException {
        try (var in = Files.newInputStream(file)) {
            return new String(in.readNBytes(bytes), StandardCharsets.UTF_8);
        }
    }

    private static String tail(Path file, int bytes) throws IOException {
        try (var in = new RandomAccessFile(file.toFile(), "r")) {
            var buffer = new byte[bytes];

            in.seek(in.length() - bytes);
            in.readFully(buffer);
            return new String(buffer, StandardCharsets.UTF_8);
        }
    }

    /// The document's size by what it must be: the wrapper, and for each report its entry's opening and closing text and its bytes less the declaration.
    private static long expectedSize(Path workspace, List<Path> files) throws IOException {
        var size = (long) (OPEN.length() + CLOSE.length());

        for (var file : files) {
            var path = workspace.relativize(file).toString();

            size += ("<report path=\"" + path + "\">\n").length() + Files.size(file) - ReportTreeFixture.DECLARATION.length() + "\n</report>\n".length();
        }
        return size;
    }

    private static List<Spec> few(long big) {
        var specs = new ArrayList<Spec>();

        specs.add(new Spec("m-big-1", "Big1", big, false));
        specs.add(new Spec("m-big-2", "Big2", big, false));
        specs.add(new Spec("m-big-3", "Big3", big, false));
        specs.add(new Spec("m-z-failing", "Red", 100, true));
        for (var i = 0; i < 200; i++) {
            specs.add(new Spec("m-small-" + i, "Small" + i, 10_000, false));
        }
        return specs;
    }

    @Test
    void reportsFarLargerThanTheHeapAreStreamedIntoTheDocument_andTheDocumentIsCorrect(@TempDir Path root) throws Exception {
        var ws = root.resolve("ws");
        var out = root.resolve("out");
        var workspace = ws.resolve(ID);
        var files = ReportTreeFixture.reports(workspace, few(100 * MIB));

        ReportTreeFixture.run(out.resolve(ID));
        var ended = child("parts", "64m", root.resolve("tickets"), ws, out);
        var document = root.resolve("tickets").resolve(ID).resolve(UploadPaths.REPORTS);

        assertThat(ended.exit()).as("the archive under a 64 MiB heap over %d MiB of reports: %s", Files.size(files.get(0)) * 3 / MIB, ended.output()).isZero();
        assertThat(Files.size(document)).as("the document is the parts plus the wrapper").isEqualTo(expectedSize(workspace, files));
        assertThat(head(document, 120)).as("the failing report comes first, behind the root").startsWith(OPEN + "<report path=\"m-z-failing/target/surefire-reports/TEST-Red.xml\">\n\n<testsuite");
        assertThat(tail(document, 40)).as("the document ends with its last entry and the root's end").endsWith("</testsuite>\n\n</report>\n" + CLOSE);
    }

    @Test
    void theArchiveOfReportsFarLargerThanTheHeapIsMadeAndKeptWithinTheStoredBound(@TempDir Path root) throws Exception {
        var ws = root.resolve("ws");
        var out = root.resolve("out");
        var files = ReportTreeFixture.reports(ws.resolve(ID), few(100 * MIB));

        ReportTreeFixture.run(out.resolve(ID));
        var ended = child("assemble", "128m", root.resolve("tickets"), ws, out);
        var archive = Files.readAllBytes(root.resolve("tickets").resolve(ID).resolve(UploadPaths.ARCHIVE));
        var members = ArchiveSealTest.Tar.members(archive);

        assertThat(ended.exit()).as("the archive under a 128 MiB heap: %s", ended.output()).isZero();
        assertThat(Files.size(root.resolve("tickets").resolve(ID).resolve(UploadPaths.REPORTS))).as("the document on the disk is whole").isEqualTo(expectedSize(ws.resolve(ID), files));
        assertThat(archive.length).as("the tar is cut to the bound, not the document's size").isLessThan(16 * (int) MIB);
        assertThat(new String(members.get("reports.xml"), StandardCharsets.UTF_8)).as("the failing report is inside what the bound keeps").contains("<failure message=\"m\">boom</failure>");
    }

    /// The incident of 2026-12-15 (bigboy, agent 444e029f): 3972 report files of 253 MiB, the largest 98 MB, 31 MB and 10 MB, under the agent's real `-Xmx` of that day (1152 MiB). It ran out of heap on every start. Replayed under today's derived heap, 448 MiB (#567).
    @Test
    void theIncidentsTreeIsArchivedUnderTheAgentsRealHeap(@TempDir Path root) throws Exception {
        var ws = root.resolve("ws");
        var out = root.resolve("out");
        var specs = new ArrayList<Spec>();

        specs.add(new Spec("m-a", "ProvisioningModelTest$SeededRuns", 98_000_000, false));
        specs.add(new Spec("m-b", "Second", 31_000_000, false));
        specs.add(new Spec("m-c", "Third", 10_000_000, true));
        for (var i = 0; i < 3969; i++) {
            specs.add(new Spec("m-" + (i % 40), "Case" + i, 28_000, i % 500 == 7));
        }
        var files = ReportTreeFixture.reports(ws.resolve(ID), specs);

        ReportTreeFixture.run(out.resolve(ID));
        var ended = child("assemble", "469762048", root.resolve("tickets"), ws, out);
        var document = root.resolve("tickets").resolve(ID).resolve(UploadPaths.REPORTS);

        assertThat(files).as("the incident's file count").hasSize(3972);
        assertThat(ended.exit()).as("the incident's tree under the agent's heap: %s", ended.output()).isZero();
        assertThat(Files.size(document)).isEqualTo(expectedSize(ws.resolve(ID), files));
        assertThat(Files.exists(root.resolve("tickets").resolve(ID).resolve(UploadPaths.ARCHIVE))).as("the archive was kept").isTrue();
    }

    /// #378 recurred on 2026-12-15 (13:18 to 15:18 CET) with `log-tail.txt` of 176 MB beside 451 MB of reports: the build log is bounded too. Its archive member is the log's last `ArchiveTars.LOG_LIMIT` bytes,
    /// read from the end of the file, and the log is streamed from `mvn.log` into `log-tail.txt`: a log of 300 MiB goes through a JVM of 64 MiB.
    @Test
    void aBuildLogFarLargerThanTheHeapIsCutToItsLastBytesAndNeverReadWhole(@TempDir Path root) throws Exception {
        var ws = root.resolve("ws");
        var out = root.resolve("out");

        ReportTreeFixture.reports(ws.resolve(ID), List.of(new Spec("m-a", "A", 1000, true)));
        ReportTreeFixture.runWithLog(out.resolve(ID), 300 * MIB);
        var ended = child("assemble", "64m", root.resolve("tickets"), ws, out);
        var ticket = root.resolve("tickets").resolve(ID);
        var members = ArchiveSealTest.Tar.members(Files.readAllBytes(ticket.resolve(UploadPaths.ARCHIVE)));
        var log = new String(members.get("log"), StandardCharsets.UTF_8);

        assertThat(ended.exit()).as("the archive of a 300 MiB log under a 64 MiB heap: %s", ended.output()).isZero();
        assertThat(Files.size(ticket.resolve(UploadPaths.LOG_TAIL))).as("the whole log was streamed to log-tail.txt").isEqualTo(300 * MIB);
        assertThat(log).as("the log member is the log's last bytes, cut at the bound").hasSize(2 << 20).endsWith(ReportTreeFixture.LAST_LINE);
    }
}

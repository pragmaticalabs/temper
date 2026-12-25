package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.ArchiveParts;
import org.pragmatica.temper.v2.agent.adapter.ArchiveTars;
import org.pragmatica.temper.v2.agent.adapter.DiskArchiveStore;
import org.pragmatica.temper.v2.agent.unit.Archive;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/// #583: what a failed test class printed survives the archive's bound, however much another failed class printed, and so do the dumps of a test JVM that crashed.
class FailedReportsShareTheArchiveTest {
    private static final TicketId ID = TicketId.fromWire("t00000000001");
    private static final int MIB = 1 << 20;

    @TempDir
    private Path root;

    private Path workspace() {
        return root.resolve("ws").resolve(ID.value());
    }

    private Path file(String path, String text) {
        var file = workspace().resolve(path);

        ReportTreeFixture.write(file, text);
        return file;
    }

    /// A failed class's report of about `bytes` whose first and last output lines are its own.
    private Path failed(String name, int bytes) {
        return file("m/target/surefire-reports/TEST-" + name + ".xml",
                    "<testsuite name=\"" + name + "\">\n<system-out>first line of " + name + "\n" + "x".repeat(bytes) + "\nlast line of " + name
                    + "</system-out>\n<testcase name=\"t\"><failure message=\"boom " + name + "\"/></testcase>\n</testsuite>");
    }

    private void passed(String name, int bytes) {
        file("m/target/surefire-reports/TEST-" + name + ".xml", "<testsuite name=\"" + name + "\"><system-out>" + "y".repeat(bytes) + "</system-out></testsuite>");
    }

    private Archive archive() {
        ReportTreeFixture.run(root.resolve("out").resolve(ID.value()));
        return DiskArchiveStore.diskArchiveStore(root.resolve("tickets"), root.resolve("ws"), root.resolve("out")).assemble(ID).unwrap();
    }

    private static String reports(Archive archive) {
        return new String(ArchiveSealTest.Tar.members(archive.tar()).get(ArchiveTars.REPORTS), StandardCharsets.UTF_8);
    }

    private static long cut(Archive archive) {
        return archive.ref().cuts().or(List.of()).stream().filter(cut -> ArchiveTars.REPORTS.equals(cut.member())).mapToLong(cut -> cut.bytes()).sum();
    }

    @Test
    void failedReports_largerThanTheRoomTogether_eachKeepsItsStartAndItsEnd() {
        failed("Large", 20 * MIB);
        failed("Larger", 30 * MIB);
        failed("Small", 1000);
        var archive = archive();
        var reports = reports(archive);

        for (var name : new String[]{"Small", "Large", "Larger"}) {
            assertThat(reports.contains("first line of " + name + "\n")).as("the start of " + name).isTrue();
            assertThat(reports.contains("last line of " + name + "<")).as("the end of " + name).isTrue();
            assertThat(reports.contains("boom " + name + "\"")).as("the failure of " + name).isTrue();
        }
        assertThat(reports.contains("TEST-Small.xml\">\n")).as("the small one is whole and carries no cut").isTrue();
        assertThat(reports.endsWith("</reports>\n")).as("the document reaches its end").isTrue();
        assertThat(reports.length()).as("the room is used").isGreaterThan(12 * MIB);
    }

    /// The report says how much of it is missing, twice, and the record's cut is the sum of them.
    @Test
    void failedReports_cut_sayHowMuchAndTheRecordCountsIt() throws IOException {
        var large = Files.size(failed("Large", 20 * MIB));
        var larger = Files.size(failed("Larger", 30 * MIB));
        var archive = archive();
        var reports = reports(archive);
        var cuts = Pattern.compile("<report path=\"[^\"]*\" cut=\"(\\d+)\">").matcher(reports).results().mapToLong(found -> Long.parseLong(found.group(1))).toArray();

        assertThat(cuts).hasSize(2);
        for (var cut : cuts) {
            assertThat(reports.contains("\n[" + cut + " bytes left out]\n")).as("the gap of " + cut).isTrue();
        }
        assertThat(cut(archive)).isEqualTo(cuts[0] + cuts[1]);
        var kept = reports.length() - reports.replaceAll("(?s)<report path=\"[^\"]*\" cut=\"\\d+\">\n.*?\n</report>\n", "").length();
        var texts = Pattern.compile("(?m)^<report path=.*\n|^\\[\\d+ bytes left out]\n|^</report>\n").matcher(reports).results().mapToLong(found -> found.group().length()).sum() + 4;

        assertThat(kept - texts).as("the bytes kept and the bytes cut are the two files").isEqualTo(large + larger - cuts[0] - cuts[1]);
    }

    @Test
    void failedReport_withinTheRoom_isWholeAndThePassingOnesAreCutFirst() throws IOException {
        var report = Files.readString(failed("Large", 10 * MIB));

        passed("Quiet", 9 * MIB);
        var archive = archive();

        assertThat(reports(archive).contains(report)).isTrue();
        assertThat(reports(archive).contains(" cut=\"")).isFalse();
        assertThat(cut(archive)).isPositive();
    }

    @Test
    void dumps_standAfterTheFailedReports_boundedAndEscaped() throws IOException {
        failed("Crashed", 1000);
        passed("Quiet", 1000);
        file("m/target/surefire-reports/2026-12-25T06-00-00_000.dump", "\"main\" at Foo.<init> & more");
        file("m/hs_err_pid42.log", "z".repeat(200 << 10));
        file("m/java_pid42.hprof", "secret heap");
        file("m/src/notes.dump", "not beside a report");
        Files.setLastModifiedTime(file("n/target/surefire-reports/old.dumpstream", "of an earlier run"), FileTime.from(Instant.now().minusSeconds(200_000)));
        var reports = reports(archive());

        assertThat(reports).contains("<dump path=\"m/target/surefire-reports/2026-12-25T06-00-00_000.dump\">\n&quot;main&quot; at Foo.&lt;init> &amp; more\n</dump>\n");
        assertThat(reports).contains("<dump path=\"m/hs_err_pid42.log\">\nzzz").contains("z\n[first 131072 of 204800 bytes]\n</dump>\n").doesNotContain("z".repeat(131_073));
        assertThat(reports).contains("<dump path=\"m/java_pid42.hprof\">\n\n[first 0 of 11 bytes]\n</dump>\n").doesNotContain("secret heap");
        assertThat(reports).doesNotContain("notes.dump").doesNotContain("old.dumpstream");
        assertThat(reports.indexOf("<dump")).isBetween(reports.indexOf("TEST-Crashed.xml"), reports.indexOf("TEST-Quiet.xml"));
    }

    /// The limit is spent by bytes: many small `.dumpstream` files do not push out the `hs_err` file, whose name sorts after theirs.
    @Test
    void dumps_small_areAllKept_theStreamsLast() {
        failed("Crashed", 1000);
        for (var i = 10; i < 40; i++) {
            file("a/target/surefire-reports/" + i + ".dumpstream", "stream " + i);
        }
        file("m/hs_err_pid7.log", "the crash");
        var reports = reports(archive());

        assertThat(reports).contains("stream 10\n").contains("stream 39\n").contains("the crash\n").doesNotContain("path=\"more\"");
        assertThat(reports.indexOf("the crash")).isLessThan(reports.indexOf("stream 10"));
    }

    @Test
    void dumps_moreThanTheRoomForThem_areNamed() {
        failed("Crashed", 1000);
        for (var i = 0; i < 5; i++) {
            file("m/hs_err_pid" + i + ".log", "z".repeat(200 << 10));
        }
        for (var i = 10; i < 35; i++) {
            file("a/target/surefire-reports/" + i + ".dumpstream", "stream " + i);
        }
        var reports = reports(archive());

        assertThat(reports).contains("<dump path=\"m/hs_err_pid3.log\">").doesNotContain("<dump path=\"m/hs_err_pid4.log\">").doesNotContain("stream 10");
        assertThat(reports).contains("<dump path=\"more\">\n26 more dump files, not kept:\nm/hs_err_pid4.log\na/target/surefire-reports/10.dumpstream\n")
                           .contains("28.dumpstream\nand 6 more\n</dump>\n").doesNotContain("29.dumpstream");
    }

    /// Extra material never changes a job's outcome: the archive stands with the failed report in it, whatever lies where a dump could.
    @Test
    void aDirectoryOrALinkNamedLikeADump_isNoDump() throws IOException {
        failed("Crashed", 1000);
        file("m/hs_err_pid7/inside.txt", "a directory");
        file("m/heap.hprof/inside.txt", "a directory");
        file("m/target/surefire-reports/x.dump/inside.txt", "a directory");
        Files.createSymbolicLink(workspace().resolve("m/hs_err_pid8.log"), file("m/secret.txt", "behind a link"));

        assertThat(reports(archive())).contains("boom Crashed").doesNotContain("<dump").doesNotContain("behind a link");
    }

    @Test
    void aDumpThatCannotBeRead_isAnEntryThatSaysWhy() throws IOException {
        failed("Crashed", 1000);
        var log = file("m/hs_err_pid7.log", "the crash");
        var heap = file("m/java_pid7.hprof", "secret heap");

        Files.setPosixFilePermissions(log, PosixFilePermissions.fromString("---------"));
        Files.setPosixFilePermissions(heap, PosixFilePermissions.fromString("---------"));
        assumeThat(Files.isReadable(log)).as("root reads every file").isFalse();
        var reports = reports(archive());

        assertThat(reports).contains("boom Crashed").contains("<dump path=\"m/hs_err_pid7.log\">\nnot read: AccessDeniedException\n</dump>\n");
        assertThat(reports).as("a heap dump is never opened").contains("<dump path=\"m/java_pid7.hprof\">\n\n[first 0 of 11 bytes]\n</dump>\n");
    }

    /// What the walk found can be gone, or be a link, when it is read.
    @Test
    void aDumpThatChangedAfterTheWalk_isAnEntryThatSaysWhy() throws IOException {
        var link = Files.createSymbolicLink(root.resolve("hs_err_pid2.log"), Files.writeString(root.resolve("secret.txt"), "behind a link"));
        var dumps = List.of(new ArchiveParts.Dump(root.resolve("hs_err_pid1.log"), "m/hs_err_pid1.log"),
                            new ArchiveParts.Dump(root.resolve("a.hprof"), "m/a.hprof"),
                            new ArchiveParts.Dump(link, "m/hs_err_pid2.log"));
        var entries = new String(ArchiveParts.dumpEntries(dumps), StandardCharsets.UTF_8);

        assertThat(entries).contains("<dump path=\"m/hs_err_pid1.log\">\nnot read: NoSuchFileException\n</dump>\n")
                           .contains("<dump path=\"m/a.hprof\">\nnot read: NoSuchFileException\n</dump>\n")
                           .contains("<dump path=\"m/hs_err_pid2.log\">\nnot read: ").doesNotContain("behind a link");
    }

    /// A short log leaves its room to the reports.
    @Test
    void failedReports_takeTheRoomAShortLogLeaves() {
        failed("Large", 20 * MIB);

        assertThat(reports(archive()).length()).isGreaterThan((int) (ArchiveTars.ARCHIVE_LIMIT - MIB));
    }
}

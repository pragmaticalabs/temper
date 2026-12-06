package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V233-R2 follow-up (#235): which END of a cut member the archive keeps. A LOG member keeps its last bytes (a build log fails at
/// its end); a structured member (`reports.xml`) keeps its first bytes (a cut at the end of an XML document loses the closing, not
/// the opening: the first bytes are the ones a reader can still parse). The cut is named in the record either way (member and bytes:
/// `ArchiveRef.Cut` names no end, so the end is the member kind's, written at `ArchiveTars` and `Cut`).
class ArchiveCutKeepsTheEndOfALogTest {
    private static final String SHOW = UnitShowFixture.ended("exit-code", "exited", 1);
    private static final int LOG_BOUND = 2 << 20;
    private static final String HEAD = "FIRST LINE of the log\n";
    private static final String FINAL_LINE = "BUILD FAILURE at the very end\n";

    private static byte[] around(String head, int total, String last) {
        var bytes = new byte[total];

        Arrays.fill(bytes, (byte) '.');
        System.arraycopy(head.getBytes(StandardCharsets.UTF_8), 0, bytes, 0, head.length());
        System.arraycopy(last.getBytes(StandardCharsets.UTF_8), 0, bytes, total - last.length(), last.length());
        return bytes;
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    void anOversizeLogMember_keepsItsFinalLine_andLosesItsFirst(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log(around(HEAD, LOG_BOUND + 4096, FINAL_LINE));

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var log = text(ArchiveSealTest.Tar.members(fixture.keptArchive()).get("log"));

        assertThat(log).as("the log member, cut to its bound").hasSize(LOG_BOUND).endsWith(FINAL_LINE).doesNotContain("FIRST LINE");
    }

    @Test
    void anOversizeReportsMember_keepsItsFirstBytes_andLosesItsLast(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log("tail\n".getBytes(StandardCharsets.UTF_8))
                                                .reports(around("<testsuite name=\"first\">", 20 << 20, "</testsuite>LAST"));

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var reports = text(ArchiveSealTest.Tar.members(fixture.keptArchive()).get("reports.xml"));

        assertThat(reports).as("the reports member, cut").startsWith("<testsuite name=\"first\">").doesNotContain("LAST");
    }

    @Test
    void bothCut_eachKeepsItsOwnEnd_andBothAreNamed(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log(around(HEAD, LOG_BOUND + 1, FINAL_LINE))
                                                .reports(around("<testsuite name=\"first\">", 20 << 20, "</testsuite>LAST"));

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var members = ArchiveSealTest.Tar.members(fixture.keptArchive());
        var record = new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);

        assertThat(text(members.get("log"))).endsWith(FINAL_LINE);
        assertThat(text(members.get("reports.xml"))).startsWith("<testsuite name=\"first\">");
        assertThat(record).contains("\"member\":\"log\"").contains("\"member\":\"reports.xml\"");
    }
}

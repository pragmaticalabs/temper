package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;

import org.pragmatica.temper.v2.protocol.record.RecordBound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V233-R1 item 2: the seal enforces `RecordBound.STORED_LIMIT` over EVERY archive member, not only the log's 2 MiB. A reports file
/// that would put the pair over the limit is cut at the seal, deterministically, and the record names the cut (member and bytes), so an
/// upload is never refused `TooLarge` on every poll for a pair the seal itself made.
class ArchiveStoredLimitSealTest {
    private static final String SHOW = UnitShowFixture.ended("exit-code", "exited", 1);
    private static final int LOG_BOUND = 2 << 20;

    private static byte[] filled(int size, char with) {
        var bytes = new byte[size];

        Arrays.fill(bytes, (byte) with);
        return bytes;
    }

    private static String recordText(SealFixture fixture) {
        return new String(fixture.written.getFirst().bytes(), StandardCharsets.UTF_8);
    }

    @Test
    void aHugeReportsFile_isSealedUnderTheLimit_andTheRecordNamesTheCut(@TempDir Path root) {
        var reports = filled(20 << 20, 'r');
        var fixture = SealFixture.of(root, SHOW).log("tail\n".getBytes(StandardCharsets.UTF_8)).reports(reports);

        fixture.sealer().seal(fixture.job(false)).unwrap();
        var kept = fixture.keptArchive();
        var members = ArchiveSealTest.Tar.members(kept);
        var cut = reports.length - members.get("reports.xml").length;

        assertThat((long) kept.length + fixture.written.getFirst().bytes().length).as("the pair the seal made").isLessThanOrEqualTo(RecordBound.STORED_LIMIT);
        assertThat(cut).as("the reports member was cut").isPositive();
        assertThat(recordText(fixture)).as("the record names the member that was cut").contains("\"member\":\"reports.xml\"");
        assertThat(recordText(fixture)).as("and how many bytes").contains("\"bytes\":" + cut);
    }

    @Test
    void aLogCutToItsBound_isNamedInTheRecordToo(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log(filled(LOG_BOUND + 7, 'l'));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(recordText(fixture)).contains("\"member\":\"log\"").contains("\"bytes\":7");
    }

    @Test
    void membersWithinTheLimit_areNotCut_andTheRecordNamesNoCut_aPin(@TempDir Path root) {
        var fixture = SealFixture.of(root, SHOW).log(filled(1024, 'l')).reports(filled(4096, 'r'));

        fixture.sealer().seal(fixture.job(false)).unwrap();

        assertThat(recordText(fixture)).doesNotContain("\"member\"");
        assertThat(ArchiveSealTest.Tar.members(fixture.keptArchive()).get("reports.xml")).hasSize(4096);
    }
}

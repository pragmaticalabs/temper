package org.pragmatica.temper.v2.temperd.agents;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// IngestRefusesOversizeLogTest (L11, delta-log-laneclose 1.5; round 1 F1): ingest checks 3 and 4 over an archive whose hash IS the record's
/// `archive.sha256` (so check 2 passes and only the check under test can refuse): a `log` of 2 MiB + 1, a gzip-compressed archive, an
/// archive without `log`, and bytes that are no tar. Each is refused `409` with nothing stored; a `log` of exactly 2 MiB is stored.
class IngestRefusesOversizeLogTest extends IngestTestBase {
    private static final int MIB = 1 << 20;

    @Test
    void logOf2MiBPlusOne_isRefused() throws Exception {
        assertRefused(archiveOf("x".repeat(2 * MIB + 1)));
    }

    @Test
    void gzipCompressedArchive_isRefused() throws Exception {
        var gzipped = new ByteArrayOutputStream();

        try (var out = new GZIPOutputStream(gzipped)) {
            out.write(archive());
        }
        assertRefused(gzipped.toByteArray());
    }

    @Test
    void archiveWithoutLog_isRefused() throws Exception {
        var members = new LinkedHashMap<String, byte[]>();

        members.put("report.xml", REPORT.getBytes(StandardCharsets.UTF_8));
        assertRefused(tar(members));
    }

    @Test
    void bytesThatAreNoTar_areRefused() throws Exception {
        assertRefused("this is not an archive of any kind".repeat(40).getBytes(StandardCharsets.UTF_8));
    }

    /// The archive is canonical (round 1 F1): a tar naming `log` twice is refused by the reader, whichever member a reader would keep.
    /// The probe is a 3 MiB `log` then a 2 B `log`: the size check sees only the last one and would store it.
    @Test
    void aTarWithTwoLogMembers_isRefused_theBigOneFirst() throws Exception {
        assertRefused(TestArchive.tarOf(List.of(Map.entry("log", "x".repeat(3 * MIB).getBytes(StandardCharsets.UTF_8)),
                                                Map.entry("log", "ok".getBytes(StandardCharsets.UTF_8)))));
    }

    @Test
    void aTarWithTwoLogMembers_isRefused_theSmallOneFirst() throws Exception {
        assertRefused(TestArchive.tarOf(List.of(Map.entry("log", "ok".getBytes(StandardCharsets.UTF_8)),
                                                Map.entry("log", "again".getBytes(StandardCharsets.UTF_8)))));
    }

    @Test
    void aTarWithTwoReportMembersOfOneName_isRefused() throws Exception {
        assertRefused(TestArchive.tarOf(List.of(Map.entry("log", "ok".getBytes(StandardCharsets.UTF_8)),
                                                Map.entry("report.xml", REPORT.getBytes(StandardCharsets.UTF_8)),
                                                Map.entry("report.xml", REPORT.getBytes(StandardCharsets.UTF_8)))));
    }

    @Test
    void logOfExactly2MiB_isStored() throws Exception {
        var exact = archiveOf("x".repeat(2 * MIB));
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", exact);
        arrangeSealed(record);

        assertThat(upload(record, exact).statusCode()).isEqualTo(201);
        assertThat(query("SELECT count(*) FROM archives")).isEqualTo("1");
    }

    private void assertRefused(byte[] archive) throws Exception {
        var record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);

        var refused = upload(record, archive);

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(409);
        assertNothingStored();
        assertThat(get(SUBMIT_KEY, "/api/v1/alarms").body()).contains("upload-refused(" + ID + ")");
    }
}

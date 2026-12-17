package org.pragmatica.temper.v2.temperd.agents;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.pragmatica.temper.v2.agent.adapter.ArchiveTars;
import org.pragmatica.temper.v2.agent.adapter.HttpRecordTransport;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.protocol.record.RecordBound;
import org.pragmatica.temper.v2.protocol.record.TicketId;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-RPAB-BOUND: ONE bound, `RecordBound.STORED_LIMIT`, on the bytes the controller stores (the decoded record and the decoded
/// archive together). The agent's own transport (RP-A) carries exactly that many bytes to the launched controller and it is stored (the
/// `201` is the contract of the two sides, not a figure each repeats); one byte more, driven straight at the controller, is `413` with
/// nothing stored, and that refusal is the DECODED count's, because the body it came in is within the cap of the encoded read. The cap
/// of the encoded read is `RecordBound.encodedLimit()`, computed from the bound: a body at the cap reaches the decoding (an invalid
/// base64 body of that size is `400`), one character more is `413` before any decoding.
class RecordBoundHttpTest extends IngestTestBase {
    private static final String LOG = "build log\n";

    @Test
    void theAgentsTransport_carryingExactlyTheBound_isStoredWithItsArchive() throws Exception {
        var tar = tarFilledTo(13 << 20);
        var record = padded(sealedRecord(ID, HOST_A, 1, "agent-1", tar), tar.length, RecordBound.STORED_LIMIT);
        arrangeSealed(record);

        var status = HttpRecordTransport.httpRecordTransport(HttpClient.newHttpClient(),
                                                             controller(),
                                                             AgentKey.agentKey(keyOf(HOST_A)).unwrap())
                                        .put(TicketId.fromWire(ID), record.getBytes(StandardCharsets.UTF_8), tar)
                                        .unwrap()
                                        .status();

        assertThat(status).isEqualTo(201);
        assertThat(query("SELECT octet_length(raw) + (SELECT octet_length(tar) FROM archives WHERE id = '" + ID + "') FROM records WHERE id = '" + ID + "'"))
            .isEqualTo(String.valueOf(RecordBound.STORED_LIMIT));
    }

    @Test
    void oneByteOverTheBound_straightAtTheController_is413_andNothingIsStored() throws Exception {
        var tar = tarFilledTo(13 << 20);
        var record = padded(sealedRecord(ID, HOST_A, 1, "agent-1", tar), tar.length, RecordBound.STORED_LIMIT + 1);
        var body = envelope(record, tar);
        arrangeSealed(record);

        var refused = uploadBody(keyOf(HOST_A), ID, body);

        assertThat((long) body.length()).as("within the encoded cap, so the decoded count refuses").isLessThanOrEqualTo(RecordBound.encodedLimit());
        assertThat(refused.statusCode()).isEqualTo(413);
        assertNothingStored();
    }

    @Test
    void anEncodedBodyAtTheCap_reachesTheDecoding() throws Exception {
        arrangeSealed(recordJson(ID, HOST_A, 1, "agent-1"));

        var refused = uploadBody(keyOf(HOST_A), ID, bodyOfEncodedLength(RecordBound.encodedLimit()));

        assertThat(refused.statusCode()).as("not base64: refused by the decoding").isEqualTo(400);
        assertNothingStored();
    }

    @Test
    void anEncodedBodyOneCharacterPastTheCap_is413_beforeAnyDecoding() throws Exception {
        arrangeSealed(recordJson(ID, HOST_A, 1, "agent-1"));

        var refused = uploadBody(keyOf(HOST_A), ID, bodyOfEncodedLength(RecordBound.encodedLimit() + 1));

        assertThat(refused.statusCode()).as("not base64: a decoding would have said 400").isEqualTo(413);
        assertNothingStored();
    }

    /// A body of exactly `length` characters whose record part is no base64 at all.
    private static String bodyOfEncodedLength(long length) {
        var around = "{\"" + RecordBound.RECORD_FIELD + "\":\"\",\"" + RecordBound.ARCHIVE_FIELD + "\":\"\"}";

        return "{\"" + RecordBound.RECORD_FIELD + "\":\"" + "!".repeat((int) (length - around.length()))
               + "\",\"" + RecordBound.ARCHIVE_FIELD + "\":\"\"}";
    }

    /// The agent's real tar (`log`, `reports.xml`) whose reports part makes it about `size` bytes.
    private static byte[] tarFilledTo(int size) {
        var reports = new byte[size];

        Arrays.fill(reports, (byte) 'x');
        return ArchiveTars.archive(LOG.getBytes(StandardCharsets.UTF_8), LOG.getBytes(StandardCharsets.UTF_8).length, reports).unwrap().tar();
    }

    /// `record` followed by spaces (JSON allows them after the document; the hash covers them), so that the record and the archive are
    /// exactly `total` bytes together.
    private static String padded(String record, int archiveBytes, long total) {
        return record + " ".repeat((int) (total - archiveBytes - record.getBytes(StandardCharsets.UTF_8).length));
    }
}

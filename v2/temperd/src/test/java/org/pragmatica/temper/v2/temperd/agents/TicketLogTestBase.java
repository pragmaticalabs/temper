package org.pragmatica.temper.v2.temperd.agents;

import java.net.http.HttpResponse;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;

/// The log route of C-LOGLANE (delta-log-laneclose 1.3) on the HTTP launch: an ingested ticket (record and archive stored by the one
/// ingest), the route `GET /api/v1/tickets/{id}/log`, and the ways a row can be changed past ingest so each answer of the table has a
/// fixture.
abstract class TicketLogTestBase extends IngestTestBase {
    byte[] archive;
    String record;

    void arrangeIngested() throws Exception {
        archive = archive();
        record = sealedRecord(ID, HOST_A, 1, "agent-1", archive);
        arrangeSealed(record);
        assertThat(upload(record, archive).statusCode()).isEqualTo(201);
    }

    HttpResponse<String> log(String id) throws Exception {
        return get(SUBMIT_KEY, "/api/v1/tickets/" + id + "/log");
    }

    /// A tar of `log` of `bytes`, and nothing else.
    static byte[] tarOfLog(int bytes) {
        var members = new LinkedHashMap<String, byte[]>();

        members.put("log", new byte[bytes]);
        return tar(members);
    }

    /// The stored archive replaced by `tar` past ingest, with the record naming it and every hash that covers the record moved with it:
    /// the chain stays consistent, so only the archive's own checks can refuse it.
    void rewriteArchive(byte[] tar) throws Exception {
        var oldSha = sha256(archive);
        var newSha = sha256(tar);
        var text = query("SELECT convert_from(raw, 'UTF8') FROM records WHERE id = '" + ID + "'");
        var changed = text.replace(oldSha, newSha).replace("\"size\":" + archive.length, "\"size\":" + tar.length);
        var hash = hashOf(changed);

        sql("UPDATE blobs SET sha256 = '" + newSha + "', content = decode('" + hexOf(tar) + "', 'hex'), size = " + tar.length
            + " WHERE sha256 = '" + oldSha + "'");
        sql("UPDATE records SET raw = convert_to('" + changed + "', 'UTF8'), hash = '" + hash + "' WHERE id = '" + ID + "'");
        sql("UPDATE tickets SET sealed_hash = '" + hash + "' WHERE id = '" + ID + "'");
    }

    private static String hexOf(byte[] bytes) {
        return hex(bytes);
    }
}

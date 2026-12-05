package org.pragmatica.temper.v2.temperd.agents;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;

import org.pragmatica.aether.resource.db.DatabaseConnectorConfig;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.resource.db.jdbc.JdbcSqlConnectorFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.io.TimeSpan.timeSpan;

/// The record path of C-LOGLANE (delta-log-laneclose 1.1) on the HTTP launch of [AgentsTestBase]: a record that names its archive
/// (`archive {sha256, size}`, written by the agent's seal before H is computed), the archive as an uncompressed ustar tar of `log` and
/// the report XML, and an upload that carries both as `{"record_b64", "archive_b64"}` (MARKED GUESS: the wire field names of RP-B).
abstract class IngestTestBase extends AgentsTestBase {
    static final String ID = "held";

    /// The record of `host` on `epoch` with its `archive {sha256, size}` field naming `archive`.
    static String sealedRecord(String id, String host, long epoch, String version, byte[] archive) {
        return recordJson(id, host, epoch, version, archive);
    }

    static String body(String record, byte[] archive) {
        return envelope(record, archive);
    }

    /// `held` running on HOST_A epoch 1, the poll having stated `record` as sealed (so `tickets.sealed_hash` is its hash).
    void arrangeSealed(String record) throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket(ID, "RUNNING", running(HOST_A, 1), 1);
        post(HOST_A, sealedPoll(1, ID, hashOf(record)));
    }

    HttpResponse<String> upload(String record, byte[] archive) throws Exception {
        return uploadBody(keyOf(HOST_A), ID, body(record, archive));
    }

    /// The upload is stored whole or not at all: nothing of it is in the database and the ticket is still `RUNNING`.
    void assertNothingStored() throws Exception {
        assertThat(query("SELECT count(*) FROM records")).as("no records row").isEqualTo("0");
        assertThat(query("SELECT count(*) FROM blobs WHERE kind = 'archive'")).as("no archive blob").isEqualTo("0");
        assertThat(query("SELECT state FROM tickets WHERE id = '" + ID + "'")).isEqualTo("RUNNING");
    }

    SqlConnector connector() {
        var config = DatabaseConnectorConfig.databaseConnectorConfig("ingest-test", jdbcUrl(), null, null).unwrap();

        return new JdbcSqlConnectorFactory().provision(config).await(timeSpan(15).seconds()).unwrap();
    }

    static String hex(byte[] digest) {
        return HexFormat.of().formatHex(digest);
    }

    static byte[] sha(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }
}

package org.pragmatica.temper.v2.temperd.agents;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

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
    static final String LOG = "line one\nline two\n";
    static final String REPORT = "<testsuite/>";

    /// An uncompressed ustar tar of the named members, in order.
    static byte[] tar(Map<String, byte[]> members) {
        var out = new ByteArrayOutputStream();

        members.forEach((name, bytes) -> member(out, name, bytes));
        out.writeBytes(new byte[1024]);
        return out.toByteArray();
    }

    private static void member(ByteArrayOutputStream out, String name, byte[] bytes) {
        var header = new byte[512];

        put(header, 0, name);
        put(header, 100, "0000644");
        put(header, 108, "0000000");
        put(header, 116, "0000000");
        put(header, 124, String.format("%011o", bytes.length));
        put(header, 136, "00000000000");
        header[156] = '0';
        put(header, 257, "ustar");
        put(header, 263, "00");
        Arrays.fill(header, 148, 156, (byte) ' ');
        var sum = 0;

        for (var value : header) {
            sum += value & 0xff;
        }
        put(header, 148, String.format("%06o", sum));
        header[154] = 0;
        header[155] = ' ';
        out.writeBytes(header);
        out.writeBytes(bytes);
        out.writeBytes(new byte[(512 - bytes.length % 512) % 512]);
    }

    private static void put(byte[] header, int at, String text) {
        var bytes = text.getBytes(StandardCharsets.US_ASCII);

        System.arraycopy(bytes, 0, header, at, bytes.length);
    }

    static byte[] archiveOf(String log) {
        var members = new LinkedHashMap<String, byte[]>();

        members.put("log", log.getBytes(StandardCharsets.UTF_8));
        members.put("report.xml", REPORT.getBytes(StandardCharsets.UTF_8));
        return tar(members);
    }

    static byte[] archive() {
        return archiveOf(LOG);
    }

    static String sha256(byte[] bytes) {
        return Sha256.hex(bytes).unwrap();
    }

    /// The record of `host` on `epoch` with its `archive {sha256, size}` field naming `archive`.
    static String sealedRecord(String id, String host, long epoch, String version, byte[] archive) {
        var json = recordJson(id, host, epoch, version);

        return json.substring(0, json.length() - 1) + ",\"archive\":{\"sha256\":\"" + sha256(archive) + "\",\"size\":" + archive.length + "}}";
    }

    static String body(String record, byte[] archive) {
        return "{\"record_b64\":\"" + base64(record) + "\",\"archive_b64\":\"" + Base64.getEncoder().encodeToString(archive) + "\"}";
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

package org.pragmatica.temper.v2.temperd.agents;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// S3 TK2 and the blob store: a 64 MiB bundle goes in through `POST /api/v1/sources` (role `submit`, the controller names it by its
/// SHA-256) and comes out of `GET /agent/v1/sources/{sha256}` (role `agent`) byte for byte; 64 MiB + 1 is refused and stores
/// nothing (the cap is the SHIPPED `terra.toml`'s, see [AgentsTestBase]); a wrong role is refused on both routes; an unknown
/// name is `404`.
class BlobRoundTripTest extends AgentsTestBase {
    private static final int LIMIT = 64 << 20;

    @Test
    void bundleOf64MiB_roundTripsByteEqual() throws Exception {
        var content = bytes(LIMIT, 7);
        var sha = sha256(content);

        var ingested = ingest(SUBMIT_KEY, content);
        var fetched = fetchSource(keyOf(HOST_A), sha);

        assertThat(ingested.statusCode()).isEqualTo(200);
        assertThat(ingested.body()).isEqualTo(sha);
        assertThat(fetched.statusCode()).isEqualTo(200);
        assertThat(fetched.body()).isEqualTo(content);
        assertThat(query("SELECT sha256 || '/' || size FROM blobs")).isEqualTo(sha + "/" + LIMIT);
    }

    @Test
    void sameBytesTwice_areOneRow() throws Exception {
        var content = bytes(1024, 3);

        var first = ingest(SUBMIT_KEY, content);
        var second = ingest(SUBMIT_KEY, content);

        assertThat(second.body()).isEqualTo(first.body());
        assertThat(query("SELECT count(*) FROM blobs")).isEqualTo("1");
    }

    @Test
    void bundleOf64MiBPlusOne_isRefusedAndStoresNothing() throws Exception {
        var refused = refusedStatus(bytes(LIMIT + 1, 9));

        assertThat(refused).as("413, or the connection closed under the sender once the server refused the body").isIn(413, -1);
        assertThat(query("SELECT count(*) FROM blobs")).isEqualTo("0");
    }

    @Test
    void wrongRole_isRefusedOnBothRoutes() throws Exception {
        var content = bytes(1024, 5);
        var sha = sha256(content);

        assertThat(ingest(keyOf(HOST_A), content).statusCode()).as("an agent key may not ingest").isEqualTo(403);
        assertThat(query("SELECT count(*) FROM blobs")).isEqualTo("0");
        assertThat(ingest(SUBMIT_KEY, content).statusCode()).isEqualTo(200);
        assertThat(fetchSource(SUBMIT_KEY, sha).statusCode()).as("a submit key may not fetch").isEqualTo(403);
    }

    @Test
    void unknownSha_isNotFound() throws Exception {
        assertThat(fetchSource(keyOf(HOST_A), "0".repeat(64)).statusCode()).isEqualTo(404);
    }

    private int refusedStatus(byte[] content) throws Exception {
        try {
            return ingest(SUBMIT_KEY, content).statusCode();
        } catch (IOException closed) {
            return -1;
        }
    }

    private static byte[] bytes(int size, long seed) {
        var content = new byte[size];

        new Random(seed).nextBytes(content);
        return content;
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }
}

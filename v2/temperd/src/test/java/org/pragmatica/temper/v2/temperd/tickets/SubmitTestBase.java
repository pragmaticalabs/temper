package org.pragmatica.temper.v2.temperd.tickets;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.controller.TicketState.Ingested;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.temperd.rows.StateCodec;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.SubmitCommand;

import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.*;

/// The launch of the submit tests: one `temperd` over a real PostgreSQL ([TemperdHarness]) and the helpers every submit test uses:
/// a source the blob store holds, hosts with a given `H_nominal`, a submit over HTTP, and rows moved to the states a dedup target
/// is in (`RUNNING` on a host, `INGESTED` with a `PASSED` record), written through the codecs the slice reads with.
abstract class SubmitTestBase {
    static final String BUNDLE = "b".repeat(64);
    static final long GIB = 1L<< 30;
    static final String LANE = "lane-a";

    @TempDir
    Path directory;

    TemperdHarness harness;

    @BeforeEach
    void launch() throws Exception {
        harness = TemperdHarness.launch(directory);
        holdSource(BUNDLE);
    }

    @AfterEach
    void close() throws Exception {
        harness.close();
    }

    /// A plain `build` of `memGiB`, `repeat` times, `fresh` or not.
    static RawSpec raw(Option<Integer> memGiB, int repeat, boolean fresh) {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "build", List.of("verify"), List.of(), List.of(), memGiB, repeat, fresh,
                               List.of(), false, "host", Option.none());
    }

    static RawSpec raw(int memGiB) {
        return raw(Option.some(memGiB), 1, false);
    }

    void holdSource(String sha256) throws Exception {
        harness.executeInSchema("INSERT INTO blobs(sha256, content, size, last_ref_at) VALUES ('" + sha256
                                + "', '\\x00'::bytea, 1, now() - interval '1 day')");
    }

    /// An `ACTIVE` host on epoch 1 with `hNominalGiB` of `H_nominal`, last polled `polledAt` (an SQL expression).
    void host(String name, String state, long hNominalGiB, String polledAt) throws Exception {
        harness.executeInSchema("INSERT INTO hosts(name, state, h_nominal, epoch, last_poll, report) VALUES ('" + name + "', '" + state
                                + "', " + hNominalGiB * GIB + ", 1, " + polledAt + ", '{\"h\":" + hNominalGiB * GIB + ",\"free\":"
                                + hNominalGiB * GIB + ",\"local_alarms\":[],\"revoked_held\":[]}'::jsonb)");
    }

    HttpResponse<String> submit(RawSpec raw) throws Exception {
        return submit(raw, Option.none(), "v1");
    }

    HttpResponse<String> submit(RawSpec raw, Option<String> pin, String agentVersion) throws Exception {
        return submitBody(body(raw, BUNDLE, pin, agentVersion));
    }

    HttpResponse<String> submitBody(String body) throws Exception {
        return harness.postJson("/api/v1/tickets", SUBMIT_KEY, body);
    }

    static String body(RawSpec raw, String source, Option<String> pin, String agentVersion) {
        return ProtocolJson.mapper().writeAsString(SubmitCommand.submitCommand(LANE, raw, source, pin, agentVersion)).unwrap();
    }

    static String idOf(HttpResponse<String> response) {
        return json(response.body()).get("id").asString();
    }

    static boolean isDedup(HttpResponse<String> response) {
        return json(response.body()).get("dedup").asBoolean();
    }

    long tickets() throws Exception {
        return Long.parseLong(harness.queryString("SELECT count(*) FROM tickets"));
    }

    /// `RUNNING(host, epoch 1)`, as an agent's accepted offer leaves the row.
    void running(String id, String host) throws Exception {
        harness.executeInSchema("UPDATE tickets SET state = 'RUNNING', state_detail = '{\"host\":\"" + host
                                + "\",\"epoch\":1,\"cancel_requested\":false}'::jsonb WHERE id = '" + id + "'");
    }

    /// `INGESTED` with a green record stored under its hash.
    void passed(String id) throws Exception {
        var columns = StateCodec.encode(Ingested.ingested("hash-" + id, UtcInstant.utcInstant(Instant.now()).unwrap())).unwrap();

        harness.executeInSchema("UPDATE tickets SET state = '" + columns.state() + "', state_detail = '" + columns.detail()
                                + "'::jsonb, sealed_hash = 'placeholder' WHERE id = '" + id + "'");
        harness.insertRecord(id, "hash-" + id, record(id, Exit.Exited.exited(0), Option.some(0), Option.none()));
    }
}

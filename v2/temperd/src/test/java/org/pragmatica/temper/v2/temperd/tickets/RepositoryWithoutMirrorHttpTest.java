package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.AGENT_KEY;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.SHA;

/// #565 through the wire and the stored row: the mirrors a poll names decide what the next submit and the next poll get. `host(...)` inserts a report from before the
/// field existed, so every test here also reads an old row.
class RepositoryWithoutMirrorHttpTest extends SubmitTestBase {
    private static final String TEMPER = "pragmaticalabs/temper";
    private static final String OTHER = "pragmaticalabs/other";

    private static PollBody idle() {
        return new PollBody(1, "v1", "terms", 8 * GIB, 8 * GIB, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(),
                            List.of(), List.of(), List.of());
    }

    private static RawSpec raw(String repo, String kind) {
        return RawSpec.rawSpec(repo, SHA, kind, List.of(kind.equals("script") ? "ops/check.sh" : "verify"), List.of(), List.of(), Option.some(4), 1, false,
                               kind.equals("mutate") ? List.of("m1") : List.of(), false, "host", Option.some(600));
    }

    private String polled(PollBody body) throws Exception {
        var response = harness.postJson("/agent/v1/poll", AGENT_KEY, ProtocolJson.mapper().writeAsString(body).unwrap());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response.body();
    }

    private void hostNaming(String name, String state, String polledAt, String mirrors) throws Exception {
        host(name, state, 8, polledAt);
        harness.executeInSchema("UPDATE hosts SET report = report || '{\"kinds\":[\"script\"],\"mirrors\":" + mirrors + "}'::jsonb WHERE name = '" + name + "'");
    }

    private String stored(String column) throws Exception {
        return harness.queryString("SELECT " + column + " FROM hosts WHERE name = 'agent-host'");
    }

    @Test
    void thePollsList_isStored_anEmptyOneToo_andAPollWithoutOneClearsIt() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");

        polled(idle().withMirrors(List.of(TEMPER)));
        assertThat(stored("report->'mirrors'->>0")).isEqualTo(TEMPER);
        polled(idle().withMirrors(List.of()));
        assertThat(stored("(report->'mirrors')::text")).isEqualTo("[]");
        polled(idle());
        assertThat(stored("coalesce(report->>'mirrors', 'absent')")).isEqualTo("absent");
    }

    @Test
    void aPollWithSixtyFiveNames_isA400_andLeavesTheStoredReport() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");
        polled(idle().withMirrors(List.of(TEMPER)));

        var names = ProtocolJson.mapper().writeAsString(IntStream.range(0, 65).mapToObj(at -> "owner/r" + at).toList()).unwrap();
        var sent = ProtocolJson.mapper().writeAsString(idle()).unwrap().replaceFirst("\\{", "{\"mirrors\":" + names + ",");

        assertThat(harness.postJson("/agent/v1/poll", AGENT_KEY, sent).statusCode()).isEqualTo(400);
        assertThat(stored("(report->'mirrors')::text")).isEqualTo("[\"" + TEMPER + "\"]");
    }

    @ParameterizedTest
    @CsvSource({"build", "mutate", "exec", "script"})
    void aSubmitNoHostHasAMirrorFor_isRefusedWithTheOnesThatCanBeBuilt(String kind) throws Exception {
        hostNaming("agent-host", "ACTIVE", "now()", "[\"siy/z\"]");
        hostNaming("drained", "DRAINING", "now()", "[\"" + OTHER + "\"]");
        hostNaming("silent", "ACTIVE", "now() - interval '1 hour'", "[\"a/a\"]");
        host("retired", "RETIRED", 8, "now()");

        var refused = submit(raw(TEMPER, kind));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(refused.body()).contains("No build host has a mirror of pragmaticalabs/temper; repositories that can be built: a/a, pragmaticalabs/other, siy/z");
        assertThat(tickets()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"DRAINING, now()", "ACTIVE, now() - interval '1 hour'"})
    void aSubmitOnlyADrainedOrSilentHostHasTheMirrorFor_isAccepted(String state, String polledAt) throws Exception {
        hostNaming("agent-host", "ACTIVE", "now()", "[]");
        hostNaming("away", state, polledAt, "[\"" + TEMPER + "\"]");

        var accepted = submit(raw(TEMPER, "build"));

        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(200);
        assertThat(polled(idle().withMirrors(List.of()))).doesNotContain(idOf(accepted));
    }

    @Test
    void aFleetWithOneHostThatReportsNoList_accepts() throws Exception {
        hostNaming("agent-host", "ACTIVE", "now()", "[]");
        host("host-b", "ACTIVE", 8, "now()");

        assertThat(submit(raw(TEMPER, "build")).statusCode()).isEqualTo(200);
    }

    @Test
    void twoSpellings_giveOneTicket_storedAsTheMirrorSpellsIt() throws Exception {
        hostNaming("agent-host", "ACTIVE", "now()", "[\"PragmaticaLabs/temper\"]");

        var first = submit(raw(TEMPER, "build"));

        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        assertThat(harness.queryString("SELECT spec->>'repo' FROM tickets WHERE id = '" + idOf(first) + "'")).isEqualTo("PragmaticaLabs/temper");
        running(idOf(first), "agent-host");

        var second = submit(raw("PRAGMATICALABS/TEMPER", "build"));

        assertThat(second.statusCode()).as(second.body()).isEqualTo(200);
        assertThat(isDedup(second)).isTrue();
        assertThat(idOf(second)).isEqualTo(idOf(first));
    }
}

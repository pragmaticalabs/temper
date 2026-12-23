package org.pragmatica.temper.v2.temperd.tickets;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.AGENT_KEY;
import static org.pragmatica.temper.v2.temperd.tickets.TemperdHarness.SHA;

/// #550 through HTTP, against a real PostgreSQL: an agent built before the kind `script` never receives a script offer (the core's own is
/// `KindReportedBeforeOfferCoreTest`). Such an agent decodes the whole answer at once, so one offer of a kind it does not know costs it the
/// answer, not one ticket. Its decoder is stood in for by [OldAnswer], whose kinds are the three it was built with, read by the protocol's own
/// mapper. Breaking input: `agent-host` ACTIVE and naming no kinds, `host-b` ACTIVE and naming `script`, one WAITING script ticket, and
/// `agent-host` polls. The second test shows that the stand-in does fail on a script offer, so the first one proves something.
class ScriptOfferedOnlyWhenReportedHttpTest extends SubmitTestBase {
    private static final String SCRIPT_KIND = "\"kind\":\"script\"";

    /// The answer as an agent from before `script` reads it: only what the kind decides, every other field is ignored on read.
    record OldAnswer(long answerSeq, List<OldOffer> offers) {
        List<String> ids() {
            return offers.stream().map(OldOffer::id).toList();
        }
    }

    record OldOffer(String id, OldSpec spec) {}

    record OldSpec(OldKind kind) {}

    enum OldKind {
        build,
        mutate,
        exec
    }

    @Test
    void poll_ofAnAgentThatNamesNoKinds_whileAScriptWaits_isAnsweredWithTheBuildAlone() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");
        hostRunningScripts("host-b");

        var script = submit(script("ops/check.sh"));
        var build = submit(raw(4));

        assertThat(script.statusCode()).as(script.body()).isEqualTo(200);
        assertThat(build.statusCode()).as(build.body()).isEqualTo(200);

        var answer = poll(oldAgent());
        var read = oldDecoder(answer);

        assertThat(read.isSuccess()).as("the old decoder on %s", answer).isTrue();
        assertThat(read.unwrap().ids()).containsExactly(idOf(build));
        assertThat(stateOf(idOf(script))).isEqualTo("WAITING");
    }

    @Test
    void poll_ofAnAgentThatNamesScript_isOfferedTheScript_andTheOldDecoderFailsOnThatAnswer() throws Exception {
        hostRunningScripts("agent-host");

        var script = submit(script("ops/check.sh"));

        assertThat(script.statusCode()).as(script.body()).isEqualTo(200);

        var answer = poll(oldAgent().withKinds(List.of(JobKind.values())));

        assertThat(answer).contains(SCRIPT_KIND).contains(idOf(script));
        assertThat(oldDecoder(answer).isSuccess()).as("the old decoder on %s", answer).isFalse();
        assertThat(oldDecoder(answer.replace(SCRIPT_KIND, "\"kind\":\"exec\"")).map(OldAnswer::ids).unwrap())
            .as("the kind is all the old decoder fails on").containsExactly(idOf(script));
    }

    @Test
    void submit_afterTheOnlyHostStoppedNamingScript_isRefused() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");
        poll(oldAgent().withKinds(List.of(JobKind.values())));

        var whileNamed = submit(script("ops/check.sh"));

        assertThat(whileNamed.statusCode()).as(whileNamed.body()).isEqualTo(200);

        var answer = poll(oldAgent());
        var afterwards = submit(script("ops/other.sh"));

        assertThat(oldDecoder(answer).map(OldAnswer::ids).unwrap()).isEmpty();
        assertThat(afterwards.statusCode()).as(afterwards.body()).isEqualTo(422);
        assertThat(tickets()).isEqualTo(1);
    }

    @Test
    void submit_whileNoHostNamesScript_isRefusedByTheKindsWireName() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");

        var refused = submit(script("ops/check.sh"));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(refused.body()).contains("No ACTIVE host has reported that it runs a ticket of kind script");
        assertThat(tickets()).isZero();
    }

    @Test
    void submit_pinnedToAHostThatDoesNotNameScript_isRefusedByTheKindsWireName_thoughAnotherHostRunsIt() throws Exception {
        host("agent-host", "ACTIVE", 8, "now()");
        hostRunningScripts("host-b");

        var refused = submit(script("ops/check.sh"), Option.some("agent-host"));

        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(422);
        assertThat(refused.body()).contains("Host agent-host has not reported that it runs a ticket of kind script");
        assertThat(tickets()).isZero();
    }

    private static RawSpec script(String path) {
        return RawSpec.rawSpec("pragmaticalabs/temper", SHA, "script", List.of(path, "-x"), List.of(), List.of(), Option.some(4), 1, false,
                               List.of(), false, "host", Option.some(600));
    }

    /// An `ACTIVE` host whose latest poll named `script`.
    private void hostRunningScripts(String name) throws Exception {
        host(name, "ACTIVE", 8, "now()");
        harness.executeInSchema("UPDATE hosts SET report = report || '{\"kinds\":[\"script\"]}'::jsonb WHERE name = '" + name + "'");
    }

    /// The poll an agent from before `kinds` sends: the field is not in it at all.
    private static PollBody oldAgent() {
        return new PollBody(1, "v1", "terms", 8 * GIB, 8 * GIB, 0, 0, 0, Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(),
                            List.of(), List.of(), List.of());
    }

    private String poll(PollBody body) throws Exception {
        var sent = ProtocolJson.mapper().writeAsString(body).unwrap();

        assertThat(sent.contains("\"kinds\"")).as(sent).isEqualTo(body.kinds().isPresent());

        var response = harness.postJson("/agent/v1/poll", AGENT_KEY, sent);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);

        return response.body();
    }

    private static Result<OldAnswer> oldDecoder(String answer) {
        return ProtocolJson.mapper().readString(answer, OldAnswer.class);
    }

    private String stateOf(String id) throws Exception {
        return harness.queryString("SELECT state FROM tickets WHERE id = '" + id + "'");
    }
}

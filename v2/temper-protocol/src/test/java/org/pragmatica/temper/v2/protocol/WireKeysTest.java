package org.pragmatica.temper.v2.protocol;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// M2: the poll and answer wire keys are the frozen design's (design-v2-r13.md section 5.1, the message table): `H` and
/// `H_ctl_override` are upper-case; every other key is snake_case. A controller or agent written from the design reads them.
class WireKeysTest {
    private static final org.pragmatica.json.JsonMapper MAPPER = ProtocolJson.mapper();
    private static final TicketId ID = TicketId.ticketId("t00000000001").unwrap();

    private static PollBody poll() {
        return new PollBody(7, "agent-1", "sha256:terms", 8L << 30, 4L << 30, 3L << 20, 1L << 30, 1L << 20,
                                 PollBody.Partitions.partitions(1, 2, 3),
                                 List.of(PollBody.Accepted.accepted(ID, 5)), List.of(ID), List.of(PollBody.Refused.refused(ID, "raw-selector")),
                                 List.of(ID), List.of(PollBody.Sealed.sealed(ID, "sha256:rec")), List.of("disk-low"));
    }

    private static AnswerBody answer() {
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.none()),
                              64 * Raw.GIB)
                       .unwrap();
        var deadline = Rec.T;
        return new AnswerBody(9, Option.some(2L), List.of(AnswerBody.Offer.offer(ID, 6, spec, 600, deadline, "sha256:src")),
                                     List.of(ID), List.of(ID), List.of(ID), List.of(ID), Option.some(1L << 30),
                                     Option.some(AnswerBody.DesiredAgent.desiredAgent(Raw.SHA, "sha256:agent")), List.of("alarm"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object body) {
        return MAPPER.readString(MAPPER.writeAsString(body).unwrap(), Map.class).unwrap();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> keys(Object node) {
        return new TreeSet<>(((Map<String, Object>) node).keySet());
    }

    @SuppressWarnings("unchecked")
    private static Object first(Object list) {
        return ((List<Object>) list).getFirst();
    }

    @Test
    void pollBody_writesTheDesignKeys() {
        var body = object(poll());

        assertThat(keys(body)).containsExactlyInAnyOrder("epoch", "agent_version", "terms_sha256", "H", "free", "pinned_residue", "disk_free",
                                                         "reserve_used", "partitions", "accepted", "held", "refused", "unknown", "sealed", "local_alarms");
        assertThat(keys(body.get("partitions"))).containsExactlyInAnyOrder("queue", "login", "standing");
        assertThat(keys(first(body.get("accepted")))).containsExactlyInAnyOrder("id", "seq");
        assertThat(keys(first(body.get("refused")))).containsExactlyInAnyOrder("id", "reason");
        assertThat(keys(first(body.get("sealed")))).containsExactlyInAnyOrder("id", "hash");
    }

    @Test
    void spec_writesTheRunShapeKeys() {
        var body = object(Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), true, "isolated", Option.some(900)),
                                       64 * Raw.GIB)
                                .unwrap());

        assertThat(keys(body)).contains("exclusive", "net", "run_deadline_seconds");
        assertThat(body.get("net")).isEqualTo("isolated");
    }

    @Test
    void answerBody_writesTheDesignKeys() {
        var body = object(answer());

        assertThat(keys(body)).containsExactlyInAnyOrder("answer_seq", "epoch", "offers", "running", "revoked", "cancels", "acks", "H_ctl_override",
                                                         "desired_agent", "alarms", "repos");
        assertThat(keys(first(body.get("offers")))).containsExactlyInAnyOrder("id", "seq", "spec", "budget", "deadline", "source");
        assertThat(keys(body.get("desired_agent"))).containsExactlyInAnyOrder("sha", "sha256");
    }

    @Test
    void theDesignKeys_areReadBack() {
        var read = MAPPER.readString(MAPPER.writeAsString(poll()).unwrap(), PollBody.class).unwrap();
        var back = MAPPER.readString(MAPPER.writeAsString(answer()).unwrap(), AnswerBody.class).unwrap();

        assertThat(read).isEqualTo(poll());
        assertThat(back).isEqualTo(answer());
    }
}

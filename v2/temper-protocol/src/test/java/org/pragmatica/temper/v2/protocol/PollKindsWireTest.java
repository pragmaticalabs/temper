package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.spec.JobKind;

import static org.assertj.core.api.Assertions.assertThat;

/// #550: `kinds` in the poll, in both directions of version skew. An agent built before the field sends none and its poll reads as before; a poll that carries a
/// field or a kind its reader does not know still reads, so an agent newer than its controller never loses its poll.
class PollKindsWireTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    private static PollBody poll() {
        return new PollBody(7, "agent-1", "sha256:terms", 8, 4, 0, 1, 1, PollBody.Partitions.partitions(1, 2, 3), List.of(), List.of(), List.of(), List.of(),
                            List.of(), List.of());
    }

    private static String json(PollBody body) {
        return MAPPER.writeAsString(body).unwrap();
    }

    @Test
    void aPollThatNamesNoKinds_writesTheShapeItHadBefore_andReadsAsNone() {
        assertThat(json(poll())).doesNotContain("kinds");
        assertThat(MAPPER.readString(json(poll()), PollBody.class).unwrap().kinds()).isEqualTo(Option.none());
    }

    @Test
    void theKinds_areTheWireNames_andReadBack() {
        var named = poll().withKinds(List.of(JobKind.values()));

        assertThat(json(named)).contains("\"kinds\":[\"build\",\"mutate\",\"exec\",\"script\"]");
        assertThat(MAPPER.readString(json(named), PollBody.class).unwrap()).isEqualTo(named);
    }

    @Test
    void aKindThisReaderDoesNotKnow_doesNotFailThePoll() {
        var later = json(poll().withKinds(List.of(JobKind.SCRIPT))).replace("\"script\"", "\"script\",\"of-a-later-agent\"");

        assertThat(MAPPER.readString(later, PollBody.class).unwrap().kinds()).isEqualTo(Option.some(List.of("script", "of-a-later-agent")));
    }

    /// What a controller built before `kinds` does with it, on the same mapper settings: a field no component names is ignored.
    @Test
    void aFieldTheReaderDoesNotKnow_isIgnored() {
        var extra = json(poll()).replaceFirst("\\{", "{\"no_such_field\":[\"script\"],");

        assertThat(extra).contains("no_such_field");
        assertThat(MAPPER.readString(extra, PollBody.class).unwrap()).isEqualTo(poll());
    }
}

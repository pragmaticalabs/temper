package org.pragmatica.temper.v2.protocol;

import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.spec.JobKind;

import static org.assertj.core.api.Assertions.assertThat;

/// #565: `mirrors` on the wire. Breaking inputs: an empty list read as an absent one (a host with no mirror would be offered every job), and a list out of bound.
class PollMirrorsWireTest {
    private static final String TEMPER = "pragmaticalabs/temper";

    private static PollBody poll() {
        return new PollBody(7, "agent-1", "sha256:terms", 8, 4, 0, 1, 1, Partitions.partitions(1, 2, 3), List.of(), List.of(), List.of(), List.of(),
                            List.of(), List.of());
    }

    private static String json(PollBody body) {
        return ProtocolJson.mapper().writeAsString(body).unwrap();
    }

    private static Option<PollBody> read(String json) {
        return ProtocolJson.mapper().readString(json, PollBody.class).option();
    }

    private static List<String> names(int count) {
        return IntStream.range(0, count).mapToObj(at -> "owner/repo-" + at).toList();
    }

    private static String naming(List<String> names) {
        return json(poll()).replaceFirst("\\{", Matcher.quoteReplacement("{\"mirrors\":" + ProtocolJson.mapper().writeAsString(names).unwrap() + ","));
    }

    @Test
    void aPollThatNamesNoMirrors_hasNoSuchField_andReadsAsNone() {
        assertThat(json(poll())).doesNotContain("mirrors");
        assertThat(read(json(poll())).unwrap().mirrors()).isEqualTo(Option.none());
    }

    @Test
    void anEmptyList_isWritten_andIsNotAnAbsentOne() {
        var empty = poll().withMirrors(List.of());

        assertThat(json(empty)).contains("\"mirrors\":[]");
        assertThat(read(json(empty)).unwrap().mirrors()).isEqualTo(Option.some(List.of()));
    }

    @Test
    void theMirrors_readBackAsSpelled_besideTheKinds() {
        var named = poll().withMirrors(List.of(TEMPER, "Siy/Other.repo_1")).withKinds(List.of(JobKind.BUILD));

        assertThat(read(json(named)).unwrap()).isEqualTo(named);
        assertThat(named.mirrors()).isEqualTo(Option.some(List.of(TEMPER, "Siy/Other.repo_1")));
        assertThat(poll().withKinds(List.of(JobKind.BUILD)).withMirrors(List.of(TEMPER)).kinds()).isEqualTo(Option.some(List.of("build")));
    }

    @Test
    void sixtyFourNames_areRead_andSixtyFiveRefuseThePoll() {
        assertThat(read(naming(names(64))).map(body -> body.mirrors().unwrap().size())).isEqualTo(Option.some(64));
        assertThat(read(naming(names(65))).isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "temper", "a/b/c", "/temper", "pragmaticalabs/", "pragmaticalabs/tem per", "pragmaticalabs/temper\n"})
    void aNameThatIsNoRepository_refusesThePoll(String bad) {
        assertThat(read(naming(List.of(TEMPER, bad))).isEmpty()).isTrue();
    }

    @Test
    void aNullName_refusesThePoll() {
        assertThat(read(naming(Collections.singletonList(null))).isEmpty()).isTrue();
    }
}

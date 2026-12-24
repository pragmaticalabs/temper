package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;

import static org.assertj.core.api.Assertions.assertThat;

/// O-1224: `overbook_percent` on the wire. Breaking inputs: a field written for a host that is not overbooked, a value out of bound, and a field an older agent does not know (an unknown key must not refuse the answer).
class AnswerOverbookWireTest {
    private static AnswerBody answer() {
        return new AnswerBody(9, Option.none(), List.of(), List.of(), List.of(), List.of(), List.of(), Option.none(), Option.none(), List.of());
    }

    private static String json(AnswerBody body) {
        return ProtocolJson.mapper().writeAsString(body).unwrap();
    }

    private static Option<AnswerBody> read(String json) {
        return ProtocolJson.mapper().readString(json, AnswerBody.class).option();
    }

    private static String stating(String key, int value) {
        return json(answer()).replaceFirst("\\{", "{\"" + key + "\":" + value + ",");
    }

    @Test
    void anAnswerToAHostThatIsNotOverbooked_hasNoSuchField_andReadsAsNone() {
        assertThat(json(answer())).doesNotContain("overbook");
        assertThat(read(json(answer())).unwrap().overbookPercent()).isEqualTo(Option.none());
    }

    @Test
    void thePercent_isWrittenUnderItsKey_andReadsBack() {
        var overbooked = answer().withOverbook(Option.some(150));

        assertThat(json(overbooked)).contains("\"overbook_percent\":150");
        assertThat(read(json(overbooked)).unwrap()).isEqualTo(overbooked);
        assertThat(overbooked.withOverbook(Option.none())).isEqualTo(answer());
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 175})
    void theBoundsThemselves_areRead(int percent) {
        assertThat(read(stating("overbook_percent", percent)).unwrap().overbookPercent()).isEqualTo(Option.some(percent));
    }

    @ParameterizedTest
    @ValueSource(ints = {99, 176, 0, -150})
    void aValueOutOfBound_refusesTheAnswer(int percent) {
        assertThat(read(stating("overbook_percent", percent)).isEmpty()).isTrue();
    }

    @Test
    void aKeyThisReaderDoesNotKnow_isIgnored() {
        assertThat(read(stating("a_later_key", 150)).unwrap()).isEqualTo(answer());
    }
}

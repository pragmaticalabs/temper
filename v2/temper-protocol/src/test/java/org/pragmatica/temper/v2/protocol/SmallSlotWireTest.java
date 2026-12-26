package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.poll.PollBody.Partitions;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// temper#624: the small slot on the wire (`small_slot`, an offer's `slot`, `slot_free`). Breaking inputs: a key written where nobody uses the slot, a negative
/// room, and a field an older reader does not know.
class SmallSlotWireTest {
    private static final TicketId ID = TicketId.ticketId("01JABCDEFGHJKMNPQRSTVWXYZ0").unwrap();

    private static AnswerBody.Offer offer() {
        var spec = Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, "build", List.of("verify"), List.of(), List.of(), Option.none(), 1, false, List.of(), false, "host", Option.none()),
                              64 * Raw.GIB)
                       .unwrap();
        return AnswerBody.Offer.offer(ID, 6, spec, 600, Rec.T, "sha256:src");
    }

    private static AnswerBody answer(List<AnswerBody.Offer> offers) {
        return new AnswerBody(9, Option.none(), offers, List.of(), List.of(), List.of(), List.of(), Option.none(), Option.none(), List.of());
    }

    private static PollBody poll() {
        return new PollBody(7, "agent-1", "sha256:terms", 8, 4, 0, 1, 1, Partitions.partitions(1, 2, 3), List.of(), List.of(), List.of(), List.of(),
                            List.of(), List.of());
    }

    private static <T> String json(T body) {
        return ProtocolJson.mapper().writeAsString(body).unwrap();
    }

    private static <T> Option<T> read(String json, Class<T> type) {
        return ProtocolJson.mapper().readString(json, type).option();
    }

    private static String stating(String body, String key, String value) {
        return body.replaceFirst("\\{", "{\"" + key + "\":" + value + ",");
    }

    @Test
    void withoutTheSlot_noKeyIsWritten_andAllThreeReadAsNone() {
        var answer = answer(List.of(offer()));

        assertThat(json(answer)).doesNotContain("small_slot").doesNotContain("\"slot\"");
        assertThat(json(poll())).doesNotContain("slot_free");
        assertThat(read(json(answer), AnswerBody.class).unwrap().smallSlot()).isEqualTo(Option.none());
        assertThat(read(json(answer), AnswerBody.class).unwrap().offers().getFirst().slot()).isEqualTo(Option.none());
        assertThat(read(json(poll()), PollBody.class).unwrap().slotFree()).isEqualTo(Option.none());
    }

    @Test
    void theSwitchAndTheMark_areWrittenUnderTheirKeys_andReadBack() {
        var answer = answer(List.of(offer().withSlot(Option.some(true)))).withSmallSlot(Option.some(true));

        assertThat(json(answer)).contains("\"small_slot\":true").contains("\"slot\":true");
        assertThat(read(json(answer), AnswerBody.class).unwrap()).isEqualTo(answer);
        assertThat(answer.withSmallSlot(Option.none()).smallSlot()).isEqualTo(Option.none());
    }

    @Test
    void theSwitchSurvivesTheOverbookPercent_andThePercentTheSwitch() {
        var both = answer(List.of()).withSmallSlot(Option.some(true)).withOverbook(Option.some(150));
        var other = answer(List.of()).withOverbook(Option.some(150)).withSmallSlot(Option.some(true));

        assertThat(both).isEqualTo(other);
        assertThat(both.smallSlot()).isEqualTo(Option.some(true));
    }

    @Test
    void theRoom_isWrittenUnderItsKey_andReadsBack() {
        var roomy = poll().withSlotFree(Option.some(0L));

        assertThat(json(roomy)).contains("\"slot_free\":0");
        assertThat(read(json(roomy), PollBody.class).unwrap()).isEqualTo(roomy);
        assertThat(roomy.withMirrors(List.of()).withKinds(List.of()).slotFree()).isEqualTo(Option.some(0L));
    }

    @Test
    void aNegativeRoom_refusesThePoll() {
        assertThat(read(stating(json(poll()), "slot_free", "-1"), PollBody.class).isEmpty()).isTrue();
    }

    @Test
    void aReaderWithoutTheField_ignoresIt() {
        assertThat(read(stating(json(poll()), "a_later_key", "1"), PollBody.class).unwrap()).isEqualTo(poll());
        assertThat(read(stating(json(answer(List.of())), "a_later_key", "true"), AnswerBody.class).unwrap()).isEqualTo(answer(List.of()));
    }
}

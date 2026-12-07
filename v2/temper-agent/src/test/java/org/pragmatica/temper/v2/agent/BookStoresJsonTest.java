package org.pragmatica.temper.v2.agent;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.book.AcceptRecord;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// `accept.json` (IB1 step 1) states `(id, seq)` and the resolved `b`, and nothing about a deadline (C-S11-DEADLINE); `grant.json`
/// is read for its `b` alone.
class BookStoresJsonTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();

    @Test
    void theAcceptRecordReadsBackAsWritten() {
        var record = AcceptRecord.acceptRecord(FakeTickets.id("t00000000001"), 7, 8L << 30);

        assertThat(BookStores.acceptRecord(BookStores.acceptText(record).unwrap()).unwrap()).isEqualTo(record);
    }

    @Test
    void theAcceptFileHasExactlyTheKeysIdSeqBSpecAndSource() {
        var text = BookStores.acceptText(AcceptRecord.acceptRecord(FakeTickets.id("t00000000001"), 7, 5)).unwrap();

        assertThat(MAPPER.readString(text, Map.class).unwrap().keySet()).containsExactlyInAnyOrder("id", "seq", "b", "spec", "source");
    }

    @Test
    void theSourceOfAnAcceptReadsBackAsWritten_andAnAcceptWrittenWithoutOneHasNone() {
        var record = AcceptRecord.acceptRecord(FakeTickets.id("t00000000001"), 7, 8L << 30).withSource("c".repeat(64));

        assertThat(BookStores.acceptRecord(BookStores.acceptText(record).unwrap()).unwrap().source()).isEqualTo(Option.some("c".repeat(64)));
        assertThat(BookStores.acceptRecord(BookStores.acceptText(AcceptRecord.acceptRecord(FakeTickets.id("t00000000001"), 7, 5)).unwrap()).unwrap().source()).isEqualTo(Option.none());
    }

    @Test
    void aTextWithoutAnIdIsNotAnAcceptRecord() {
        assertThat(BookStores.acceptRecord("{\"seq\":1,\"b\":2}").isFailure()).isTrue();
    }

    @Test
    void aGrantIsReadForItsBudgetAndTheOtherFieldsAreIgnored() {
        assertThat(BookStores.grantBudget("{\"epoch\":1,\"answer_seq\":3,\"baseline\":{\"k\":97},\"b\":42}").unwrap().b()).isEqualTo(42);
    }

    @Test
    void aGrantWithoutABudgetIsNotAGrantBudget() {
        assertThat(BookStores.grantBudget("{\"epoch\":1}").isFailure()).isTrue();
    }

    @Test
    void anAcceptFileThatIsAbsentIsNoneAndOneThatIsNotJsonIsAFailure() {
        var store = BookStores.jsonStore(FakeTickets.empty().bare("t00000000001").file("t00000000002", BookPaths.ACCEPT, "oops"));

        assertThat(store.accept(FakeTickets.id("t00000000001")).unwrap().isEmpty()).isTrue();
        assertThat(store.accept(FakeTickets.id("t00000000002")).isFailure()).isTrue();
    }
}

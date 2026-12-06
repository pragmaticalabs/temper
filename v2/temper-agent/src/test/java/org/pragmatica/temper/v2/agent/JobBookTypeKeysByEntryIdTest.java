package org.pragmatica.temper.v2.agent;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.book.BookEntry;
import org.pragmatica.temper.v2.agent.book.JobBook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.BookFixture.GIB;

/// C-S2-WP3-GAPS, keying held in the type: no caller can build a `JobBook` whose key is not its entry's id. The type is a final
/// class with no public constructor and no factory that takes keys, so the only way in derives each key from `BookEntry.id()`.
class JobBookTypeKeysByEntryIdTest {
    @Test
    void theTypeIsAFinalClassWithNoPublicConstructor() {
        assertThat(JobBook.class.isRecord()).isFalse();
        assertThat(Modifier.isFinal(JobBook.class.getModifiers())).isTrue();
        assertThat(JobBook.class.getConstructors()).isEmpty();
    }

    @Test
    void noPublicFactoryTakesKeys() {
        var keyed = Arrays.stream(JobBook.class.getMethods())
                                    .filter(method -> Modifier.isStatic(method.getModifiers()))
                                    .filter(method -> Arrays.asList(method.getParameterTypes()).contains(Map.class))
                                    .toList();

        assertThat(keyed).isEmpty();
    }

    @Test
    void everyEntryIsFoundUnderItsOwnId() {
        var entries = List.of(entry("t00000000001", GIB), entry("t00000000002", 2 * GIB), entry("t00000000003", 3 * GIB));
        var book = JobBook.jobBook(entries).unwrap();

        for (var entry : entries) {
            assertThat(book.find(entry.id())).isEqualTo(Option.some(entry));
        }
    }

    private static BookEntry entry(String id, long budget) {
        return BookEntry.bookEntry(FakeTickets.id(id), Option.some(BookFixture.SEQ), budget, false).unwrap();
    }
}

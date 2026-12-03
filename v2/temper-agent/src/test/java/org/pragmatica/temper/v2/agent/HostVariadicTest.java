package org.pragmatica.temper.v2.agent;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.Grammar.Shape;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S2-PARSE-2: a variadic shape is a declared key with 0..n figures, in the one grammar and read by the one parser. The
/// grammar here is the shape of `/proc/<pid>/status` (WP6 declares the real one): `Groups:` is variadic, `Threads:` has one
/// figure, every other key is read only against the generic line form (`Name:`, `Cpus_allowed_list: 0-3` hold no number).
class HostVariadicTest {
    private static final Grammar STATUS = Grammar.grammar("status",
                                                          ":",
                                                          List.of(),
                                                          Map.of("Groups", Shape.VARIADIC, "Threads", Shape.COUNT),
                                                          List.of(Shape.VARIADIC),
                                                          List.of("Groups", "Threads"));
    private static final String REST = "Threads:\t3\n";

    private static Result<HostTable> read(String text) {
        return HostText.table(STATUS, text);
    }

    private static Result<List<Long>> groups(String text) {
        return read(text).flatMap(table -> table.tokens("Groups"));
    }

    @Test
    void anEmptyGroupsLineReadsAsZeroTokens() {
        assertThat(groups("Groups:\t\n" + REST).unwrap()).isEmpty();
        assertThat(groups("Groups:\n" + REST).unwrap()).isEmpty();
        assertThat(groups("Groups: \n" + REST).unwrap()).isEmpty();
    }

    @Test
    void oneAndManyTokensAreReadInOrder() {
        assertThat(groups("Groups:\t4\n" + REST).unwrap()).containsExactly(4L);
        assertThat(groups("Groups:\t4 24 27 1000\n" + REST).unwrap()).containsExactly(4L, 24L, 27L, 1000L);
    }

    @Test
    void theVariadicLineMayStandAnywhereAndTheRequiredKeysStillMustBeThere() {
        assertThat(groups(REST + "Groups:\t1 2\n").unwrap()).containsExactly(1L, 2L);
        assertThat(groups("Groups:\t1 2\n").isFailure()).isTrue();
        assertThat(groups(REST).isFailure()).isTrue();
    }

    @Test
    void aTokenThatIsNotANumberMakesTheFileUnreadable() {
        assertThat(groups("Groups:\t4 lots 27\n" + REST).isFailure()).isTrue();
        assertThat(groups("Groups:\t0-3\n" + REST).isFailure()).isTrue();
    }

    @Test
    void aVariadicKeyRepeatedMakesTheFileUnreadable() {
        assertThat(groups("Groups:\t1\nGroups:\t2\n" + REST).isFailure()).isTrue();
    }

    @Test
    void aKeyDeclaredWithOneFigureIsNotVariadic() {
        assertThat(read("Groups:\n" + "Threads:\n").isFailure()).as("no figure").isTrue();
        assertThat(read("Groups:\n" + "Threads:\t3 4\n").isFailure()).as("two figures").isTrue();
        assertThat(read("Groups:\n" + "Threads:\t3\n").isSuccess()).isTrue();
    }

    @Test
    void anUnlistedKeyOfAnyArityIsReadAgainstTheGenericFormAndItsValueIsNeverRead() {
        var text = "Name:\tbash\nCpus_allowed_list:\t0-3,5\nSigQ:\t0/63000\nVmFlags:\n" + "Groups:\t7\n" + REST;
        var table = read(text).unwrap();

        assertThat(table.tokens("Groups").unwrap()).containsExactly(7L);
        assertThat(table.plain("Threads").unwrap()).isEqualTo(3L);
        assertThat(table.tokens("Cpus_allowed_list").isFailure()).isTrue();
        assertThat(table.plain("Name").isFailure()).isTrue();
        assertThat(table.figures().keySet()).containsExactly("Threads");
    }

    @Test
    void aLineBreakingTheGenericFormMakesTheWholeFileUnreadable() {
        assertThat(read("Name bash\nGroups:\t7\n" + REST).isFailure()).isTrue();
        assertThat(read("Groups:\t7\n" + REST + "Foo 12\n").isFailure()).isTrue();
        assertThat(read("Groups:\t7\n" + REST + "\n").isFailure()).isTrue();
    }

    @Test
    void aTokensKeyThatIsNotVariadicOrNotThereIsUnreadable() {
        var table = read("Groups:\t7\n" + REST).unwrap();

        assertThat(table.tokens("Threads").isFailure()).isTrue();
        assertThat(table.tokens("absent").isFailure()).isTrue();
    }
}

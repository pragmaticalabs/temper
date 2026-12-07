package org.pragmatica.temper.v2.agent.mutate;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// The spelling of a test id: `Class` or `Class#method`, split at the first `#` only.
class TestIdTest {
    @Test
    void textWithoutAHashIsAClassWithNoMethod() {
        assertThat(TestId.parse("org.x.ATest")).isEqualTo(TestId.testId("org.x.ATest", Option.none()));
    }

    @Test
    void textWithAHashIsTheClassBeforeItAndTheMethodAfterItWithoutTheHash() {
        assertThat(TestId.parse("BTest#lengthIsChecked"))
                .isEqualTo(TestId.testId("BTest", Option.some("lengthIsChecked")));
    }

    @Test
    void onlyTheFirstHashSplitsSoALaterOneStaysInTheMethod() {
        assertThat(TestId.parse("Outer$Inner#a#b")).isEqualTo(TestId.testId("Outer$Inner", Option.some("a#b")));
    }

    @Test
    void aTrailingHashNamesAnEmptyMethod() {
        assertThat(TestId.parse("ATest#")).isEqualTo(TestId.testId("ATest", Option.some("")));
    }

    @Test
    void theTextOfAMethodEntryIsClassHashMethodAndParsesBack() {
        var id = TestId.testId("org.x.ATest$Nested", Option.some("m(int)[2]"));

        assertThat(id.text()).isEqualTo("org.x.ATest$Nested#m(int)[2]");
        assertThat(TestId.parse(id.text())).isEqualTo(id);
    }

    @Test
    void theTextOfAClassEntryIsTheClassAlone() {
        assertThat(TestId.testId("org.x.ATest", Option.none()).text()).isEqualTo("org.x.ATest");
    }
}

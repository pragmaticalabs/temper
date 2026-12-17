package org.pragmatica.temper.v2.agent.mutate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    /// C-449-1: a bare method covers every invocation and overload of it; a spelled parameter list or index stays exact; the class
    /// part stays exact.
    @ParameterizedTest(name = "{0} covers {1}: {2}")
    @CsvSource(delimiter = '|',
               textBlock = """
                           C#m               | C#m                      | true
                           C#m               | C#m(Path)                | true
                           C#m               | C#m(String, String)[3]   | true
                           C#m               | C#m[2]                   | true
                           C#m(Path)         | C#m(Path)                | true
                           C#m(Path)         | C#m(Path)[2]             | true
                           C#m(String[])     | C#m(String[])[2]         | true
                           C#m(String[])[2]  | C#m(String[])[3]         | false
                           C#m               | C#mOther                 | false
                           C#m               | C#mOther(Path)           | false
                           C#m               | C#m2(Path)               | false
                           C#m               | C#mOther[1]              | false
                           C#m               | D#m                      | false
                           C#m(Path)         | C#m(String)              | false
                           C#m(Path)         | C#m                      | false
                           C#m(Path)[2]      | C#m(Path)                | false
                           C#m(Path)[2]      | C#m(Path)[3]             | false
                           """)
    void aBareMethodCoversItsInvocationsASpelledOneStaysExact(String entry, String failure, boolean covered) {
        assertThat(TestId.parse(entry).covers(TestId.parse(failure))).isEqualTo(covered);
    }

    /// C-457-2: the class part of an entry covers the class and the ones nested in it (`Outer` is followed by the end or `$`), for a class
    /// entry and a method entry alike; the method part of a method entry is still read as C-449-1 reads it.
    @ParameterizedTest(name = "{0} covers {1}: {2}")
    @CsvSource(delimiter = '|',
               textBlock = """
                           Outer#m           | Outer$Nested#m             | true
                           Outer#m           | a.b.Outer$Nested#m         | true
                           a.b.Outer#m       | a.b.Outer$Nested#m         | true
                           Outer#m           | Outer$A$B#m                | true
                           Outer#m           | Outer$Nested#m(Path)       | true
                           Outer#m           | Outer$Nested#m[2]          | true
                           Outer#m           | Outer$Nested#mOther        | false
                           Outer#m(Path)     | Outer$Nested#m(String)     | false
                           Outer#m           | Other$Nested#m             | false
                           Outer#m           | a.b.Other$Nested#m         | false
                           Outer#m           | OuterX#m                   | false
                           Outer#m           | OuterX$Nested#m            | false
                           Outer#m           | a.b.OuterX$Nested#m        | false
                           a.b.Outer#m       | c.b.Outer$Nested#m         | false
                           Outer$Nested#m    | Outer#m                    | false
                           a.b.Outer#m       | a.b.OuterX#m               | false
                           a.b.Outer#m       | a.b.OuterX$Nested#m        | false
                           Outer#m           | a.b.XOuter$Nested#m        | false
                           a.b.Outer         | a.b.OuterX$Nested#m        | false
                           a.b.Outer         | a.b.Outer$Nested#m         | true
                           Outer             | Outer$Nested#m             | true
                           Outer             | OuterX$Nested#m            | false
                           """)
    void anEntryCoversItsClassAndTheOnesNestedInItNeverALongerName(String entry, String failure, boolean covered) {
        assertThat(TestId.parse(entry).covers(TestId.parse(failure))).isEqualTo(covered);
    }
}

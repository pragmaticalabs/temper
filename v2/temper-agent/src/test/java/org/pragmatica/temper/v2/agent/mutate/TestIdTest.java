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

    @ParameterizedTest(name = "{0} names class {1}: {2}")
    @CsvSource(delimiter = '|',
               textBlock = """
                           a.b.Outer   | a.b.Outer       | true
                           a.b.Outer   | a.b.Outer$N     | true
                           a.b.Outer   | x.a.b.Outer     | false
                           a.b.Outer   | x.a.b.Outer$N   | false
                           Outer       | a.b.Outer       | true
                           Outer       | a.b.Outer$N     | true
                           Outer       | a.b.MyOuter     | false
                           Outer$N     | a.b.Outer$N     | true
                           """)
    void aPackageQualifiedEntryMatchesOnlyThatClass(String entry, String reported, boolean covered) {
        assertThat(TestId.parse(entry).coversClass(reported)).isEqualTo(covered);
        assertThat(TestId.parse(entry + "#m").coversClass(reported))
                .isEqualTo(covered && (reported.equals(entry) || reported.endsWith("." + entry)));
    }
}

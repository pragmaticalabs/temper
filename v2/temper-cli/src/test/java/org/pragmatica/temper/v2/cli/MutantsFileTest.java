package org.pragmatica.temper.v2.cli;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;

import static org.assertj.core.api.Assertions.assertThat;

/// #406: the CLI reads the whole definition the way the agent does (`MutantDef`, one record, one mapper), so a file the driver would refuse at the unit (`REFUSED(preflight-undecided)`) is refused at submit,
/// naming the missing field and the expected wire names; an `expect` entry that spells a method with a dot is refused too.
class MutantsFileTest {
    private static final String WHOLE = "{\"id\":\"m1\",\"file\":\"A.java\",\"old_text\":\"a\",\"new_text\":\"b\",\"expect\":[\"RedTest\",\"org.x.BlueTest\",\"GreenTest#case\",\"Outer$Inner\"]}";
    /// The lane v4011 file shape: `old`/`new` where the agent reads `old_text`/`new_text`, and `expect` as `Class.method`.
    private static final String V4011 = "{\"selector\":\"x\",\"mutants\":[{\"id\":\"m1-unreadable-entry-kept\",\"file\":\"A.java\",\"old\":\"a\",\"new\":\"b\",\"expect\":[\"RedTest.method\"]}]}";

    private static String message(String text) {
        return ProtocolSubmitCodec.PROTOCOL.definitions(text)
                          .flatMap(MutantsFile::ids)
                          .fold(cause -> cause.message(), ids -> "accepted " + ids);
    }

    @Test
    void aWholeDefinition_isAcceptedWithItsId() {
        assertThat(ProtocolSubmitCodec.PROTOCOL.definitions("{\"mutants\":[" + WHOLE + "]}").flatMap(MutantsFile::ids).unwrap()).containsExactly("m1");
    }

    @Test
    void theV4011Shape_isRefusedNamingTheMissingFieldAndTheExpectedNames() {
        assertThat(message(V4011)).contains("oldText")
                                  .contains("old_text")
                                  .contains("new_text");
    }

    @Test
    void aDefinitionMissingAnyField_isRefusedNamingIt() {
        for (var field : new String[]{"file", "old_text", "new_text", "expect"}) {
            var without = WHOLE.replaceAll(",?\"" + field + "\":(\"[^\"]*\"|\\[[^\\]]*\\])", "");

            assertThat(message("{\"mutants\":[" + without + "]}")).as(field).doesNotStartWith("accepted").contains(field.equals("file") ? "file" : snake(field));
        }
    }

    private static String snake(String field) {
        return field.equals("old_text") ? "oldText" : field.equals("new_text") ? "newText" : field;
    }

    @Test
    void anExpectEntryThatSpellsAMethodWithADot_isRefusedNamingTheEntry() {
        assertThat(message("{\"mutants\":[" + WHOLE.replace("\"RedTest\"", "\"RedTest.method\"") + "]}")).contains("RedTest.method")
                                                                                                         .contains("use \"RedTest#method\"");
    }

    @Test
    void nestedAndQualifiedSpellings_areAccepted() {
        for (var entry : new String[]{"Outer.Inner#m", "Outer.Inner", "org.x.Foo#m"}) {
            assertThat(message("{\"mutants\":[" + WHOLE.replace("\"RedTest\"", "\"" + entry + "\"") + "]}")).as(entry).isEqualTo("accepted [m1]");
        }
    }

    @Test
    void aClassWithAMethodAfterADot_isStillRefused() {
        assertThat(message("{\"mutants\":[" + WHOLE.replace("\"RedTest\"", "\"Foo.bar\"") + "]}")).contains("use \"Foo#bar\"");
    }

    @Test
    void anEmptyOrBlankExpect_isRefused() {
        assertThat(message("{\"mutants\":[" + WHOLE.replaceAll("\"expect\":\\[[^\\]]*\\]", "\"expect\":[]") + "]}")).contains("empty expect");
        assertThat(message("{\"mutants\":[" + WHOLE.replace("\"RedTest\"", "\" \"") + "]}")).contains("expects");
    }
}

package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SSTART-REFLECT, on synthetic classes (`CodecFixture`), not the live classpath: a record whose class literal is passed to a reached call
/// of the one JSON codec has its canonical constructor reached (a decoded record is built by reflection); a decode call that nothing reaches
/// reaches nothing; a class literal passed to no codec call reaches nothing. A rule that cannot go red on the last two would let any record
/// off the hook by naming it in a class literal.
class WiringCodecRuleTest {
    private static List<String> unreached() {
        var control = new ClassFileImporter().importClasses(CodecFixture.class,
                                                            CodecFixture.Root.class,
                                                            CodecFixture.Reader.class,
                                                            CodecFixture.Orphan.class,
                                                            CodecFixture.Decoded.class,
                                                            CodecFixture.Hidden.class,
                                                            CodecFixture.Plain.class,
                                                            CodecFixture.Bystander.class);

        return AgentWiring.unwired(control, CodecFixture.Root.class.getName(), "main", Set.of())
                          .stream()
                          .map(entry -> entry.substring(0, entry.indexOf(" (")))
                          .toList();
    }

    @Test
    void aRecordDecodedByAReachedCodecCall_hasItsConstructorReached() {
        assertThat(unreached()).doesNotContain(CodecFixture.Decoded.class.getName() + "#<init>(long)");
    }

    @Test
    void aRecordDecodedOnlyByAnUnreachedCodecCall_staysUnreached() {
        assertThat(unreached()).contains(CodecFixture.Hidden.class.getName() + "#<init>(long)");
    }

    @Test
    void aRecordNamedInAClassLiteralOfNoCodecCall_staysUnreached() {
        assertThat(unreached()).contains(CodecFixture.Plain.class.getName() + "#<init>(long)");
    }

    @Test
    void aClassLiteralInTheUnitOfAReachedDecode_butPassedToNoCodecCall_staysUnreached() {
        assertThat(unreached()).contains(CodecFixture.Bystander.class.getName() + "#<init>(long)");
    }
}

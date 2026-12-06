package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S6-SPLIT G1 (agent half): the unit applies exactly the definitions submitted, so a `mutants.json` whose sha256 is not the
/// submitted one is refused before any definition is read.
class MutantFileTest {
    private static final String JSON = "{\"mutants\":[{\"id\":\"m1\",\"file\":\"a/B.java\",\"oldText\":\"x\",\"newText\":\"y\",\"expect\":[\"BTest\"]}]}";

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aFileWithTheSubmittedSha_readsItsDefinitions() throws Exception {
        var defs = MutantFile.read(JSON, sha256(JSON)).unwrap();

        assertThat(defs).singleElement().satisfies(def -> {
            assertThat(def.id()).isEqualTo("m1");
            assertThat(def.file()).isEqualTo("a/B.java");
            assertThat(def.oldText()).isEqualTo("x");
            assertThat(def.newText()).isEqualTo("y");
            assertThat(def.expect()).containsExactly("BTest");
        });
    }

    @Test
    void aDefinitionChangedAfterTheShaWasTaken_isRefused() throws Exception {
        var changed = JSON.replace("\"newText\":\"y\"", "\"newText\":\"z\"");

        assertThat(MutantFile.read(changed, sha256(JSON)).isFailure()).isTrue();
    }

    @Test
    void aFileThatIsNotJson_isRefusedEvenWithItsOwnSha() throws Exception {
        assertThat(MutantFile.read("not json", sha256("not json")).isFailure()).isTrue();
    }
}

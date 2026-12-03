package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 3, item 1 (L2): an option is read from the table of Maven's options, which has `--define` and no abbreviation of it. A
/// prefix of it (`--d`, `--de`, `--def` up to `--defin`) is no row, so the token is refused as an unknown argument whatever it
/// would define: no rule has to guess what a parser with abbreviation (Maven 4, perhaps) would expand it to. The full `--define`
/// is a row, and is read like `-D`.
class AbbreviatedDefineRefusedTest {
    private static final String DEFINE = "--define";

    /// Every proper prefix of `--define` that is more than the two dashes: `--d` to `--defin`.
    static List<String> prefixes() {
        var all = new ArrayList<String>();
        for (var length = "--d".length(); length < DEFINE.length(); length++) {
            all.add(DEFINE.substring(0, length));
        }
        return all;
    }

    private static List<List<String>> spellings(String prefix, String name, String value) {
        return List.of(List.of(prefix + "=" + name + "=" + value), List.of(prefix + "=" + name), List.of(prefix, name + "=" + value), List.of(prefix, name));
    }

    static Stream<List<String>> abbreviatedSpellings() {
        return prefixes().stream().flatMap(prefix -> Stream.of(List.of("test", "FooTest"), List.of("it.test", "FooIT"), List.of("maven.repo.local", "/x"), List.of("skipITs", "true"))
                                                          .flatMap(property -> spellings(prefix, property.get(0), property.get(1)).stream()));
    }

    private static Object failureOf(List<String> spelling) {
        var args = new ArrayList<String>(List.of("clean"));
        args.addAll(spelling);
        args.add("verify");
        return Spec.parse(Raw.build(args), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("abbreviatedSpellings")
    void anAbbreviationOfDefine_isRefusedAsAnUnknownArgument_whateverItDefines(List<String> spelling) {
        var failure = failureOf(spelling);

        assertThat(failure).as(spelling.toString()).isInstanceOf(SpecError.Refused.class);
        assertThat(((SpecError.Refused) failure).reason()).as(spelling.toString()).isEqualTo(RefusalReason.UNKNOWN_ARGUMENT);
    }

    /// The plants of the checklist, spelled out.
    @Test
    void thePlants_areRefused() {
        assertThat(failureOf(List.of("--def=test=X"))).isInstanceOf(SpecError.Refused.class);
        assertThat(failureOf(List.of("--defi", "test=X"))).isInstanceOf(SpecError.Refused.class);
        assertThat(failureOf(List.of("--d", "test=X"))).isInstanceOf(SpecError.Refused.class);
        assertThat(failureOf(List.of("--de=test=X"))).isInstanceOf(SpecError.Refused.class);
    }

    /// Controls: the full spelling of a harmless property is accepted, and the full spelling of a selector is still refused by
    /// the reason of the selector.
    @Test
    void theFullSpelling_isReadLikeD() {
        for (var spelling : List.of(List.of("--define=skipITs=true"), List.of("--define", "skipITs=true"), List.of("--debug"))) {
            assertThat(failureOf(spelling)).as(spelling.toString()).isNull();
        }
        var selector = failureOf(List.of("--define", "test=FooTest"));
        assertThat(((SpecError.Refused) selector).reason()).isEqualTo(RefusalReason.RAW_SELECTOR);
    }
}

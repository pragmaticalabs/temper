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

/// Round 2, item 2 (L3): an option Maven could expand to `--define` is a definition, in every spelling. Maven 3.8.7 to 3.9.12
/// read `--define` exactly (a parse-only probe of their CLIManager: `--def=test=X` is an unrecognised option there); a parser
/// with abbreviation (commons-cli DefaultParser, which Maven 4 may use) expands any unambiguous prefix. `--d` and `--de` also
/// begin `--debug`, so they are never `--define`; every prefix from `--def` up is. Each is refused whatever the name it defines,
/// and by the reason of the name when the name is a selector or the local repository.
class AbbreviatedDefineRefusedTest {
    private static final String DEFINE = "--define";

    static List<String> prefixes() {
        var all = new ArrayList<String>();
        for (var length = "--def".length(); length <= DEFINE.length(); length++) {
            all.add(DEFINE.substring(0, length));
        }
        return all;
    }

    private static List<List<String>> spellings(String prefix, String name, String value) {
        return List.of(List.of(prefix + "=" + name + "=" + value), List.of(prefix + "=" + name), List.of(prefix, name + "=" + value), List.of(prefix, name));
    }

    static Stream<List<String>> selectorSpellings() {
        return prefixes().stream().flatMap(prefix -> Stream.of("test", "it.test").flatMap(name -> spellings(prefix, name, "FooTest").stream()));
    }

    static Stream<List<String>> repoLocalSpellings() {
        return prefixes().stream().flatMap(prefix -> spellings(prefix, "maven.repo.local", "/x").stream());
    }

    static Stream<List<String>> otherSpellings() {
        return prefixes().stream().filter(prefix -> !prefix.equals(DEFINE)).flatMap(prefix -> spellings(prefix, "skipITs", "true").stream());
    }

    private static Object failureOf(List<String> spelling) {
        var args = new ArrayList<String>(List.of("clean"));
        args.addAll(spelling);
        args.add("verify");
        return Spec.parse(Raw.build(args), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("selectorSpellings")
    void anAbbreviatedDefineOfATestSelector_isRefusedAsRawSelector(List<String> spelling) {
        var failure = failureOf(spelling);

        assertThat(failure).as(spelling.toString()).isInstanceOf(SpecError.Refused.class);
        assertThat(((SpecError.Refused) failure).reason()).as(spelling.toString()).isEqualTo(RefusalReason.RAW_SELECTOR);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("repoLocalSpellings")
    void anAbbreviatedDefineOfTheRepoLocal_isRefusedAsRawRepoLocal(List<String> spelling) {
        var failure = failureOf(spelling);

        assertThat(failure).as(spelling.toString()).isInstanceOf(SpecError.Refused.class);
        assertThat(((SpecError.Refused) failure).reason()).as(spelling.toString()).isEqualTo(RefusalReason.RAW_REPO_LOCAL);
    }

    /// An abbreviated define of any other property is refused too: the option itself is the spelling Maven may or may not
    /// expand, and the property it would define is Maven's, not ours, to read.
    @ParameterizedTest(name = "{0}")
    @MethodSource("otherSpellings")
    void anAbbreviatedDefineOfAnyProperty_isRefused(List<String> spelling) {
        assertThat(failureOf(spelling)).as(spelling.toString()).isInstanceOf(SpecError.Refused.class);
    }

    /// The plants of the checklist, spelled out.
    @Test
    void thePlants_areRefused() {
        assertThat(failureOf(List.of("--def=test=X"))).isInstanceOf(SpecError.Refused.class);
        assertThat(failureOf(List.of("--defi", "test=X"))).isInstanceOf(SpecError.Refused.class);
    }

    /// Controls: the full spelling of a harmless property, and options that begin alike but are other options, are accepted.
    @Test
    void theFullSpellingOfAHarmlessProperty_andOtherOptions_areAccepted() {
        for (var spelling : List.of(List.of("--define=skipITs=true"), List.of("--define", "skipITs=true"), List.of("--debug"), List.of("--default-foo-is-not-ours"))) {
            assertThat(failureOf(spelling)).as(spelling.toString()).isNull();
        }
    }
}

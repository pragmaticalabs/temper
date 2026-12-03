package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// The shape of a spec (`Spec.parse` after VR4): `owner/name` repo, a 40-hex sha, selection entries of the form `Class` or
/// `Class#method` with no list syntax, and a positive `--repeat` and `--mem`. A malformed spec is a typed failure.
class SpecShapeRefusedTest {
    private static RawSpec raw(String repo, String sha, List<String> tests, int repeat, Option<Integer> mem) {
        return RawSpec.rawSpec(repo, sha, "build", List.of("verify"), tests, List.of(), mem, repeat, false, List.of(), false, "host", Option.none());
    }

    private static boolean refused(RawSpec raw) {
        return Spec.parse(raw, 64 * Raw.GIB).isFailure();
    }

    @Test
    void aWellFormedSpec_isAccepted() {
        assertThat(Spec.parse(raw("pragmaticalabs/temper", Raw.SHA, List.of("FooTest#bar"), 3, Option.some(8)), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/b/c", "noslash", "/name", "owner/", "owner/na me", "owner/na$me", ""})
    void aRepoNotOfTheFormOwnerSlashName_isRefused(String repo) {
        assertThat(refused(raw(repo, Raw.SHA, List.of(), 1, Option.none()))).as("'" + repo + "'").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0123abcd", "zz", "0123456789ABCDEF0123456789ABCDEF01234567", "0123456789abcdef0123456789abcdef012345678", ""})
    void aShaThatIsNotFortyLowerCaseHex_isRefused(String sha) {
        assertThat(refused(raw("pragmaticalabs/temper", sha, List.of(), 1, Option.none()))).as("'" + sha + "'").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"A,B", "A;B", "A#", "#m", "A#m#n", "A B", "-DskipTests", "A/B"})
    void aSelectionEntryThatIsNotClassOrClassHashMethod_isRefused(String entry) {
        assertThat(refused(raw("pragmaticalabs/temper", Raw.SHA, List.of(entry), 1, Option.none()))).as("'" + entry + "'").isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -3})
    void aRepeatBelowOne_isRefused(int repeat) {
        assertThat(refused(raw("pragmaticalabs/temper", Raw.SHA, List.of(), repeat, Option.none()))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -8})
    void aMemBelowOne_isRefused(int mem) {
        assertThat(refused(raw("pragmaticalabs/temper", Raw.SHA, List.of(), 1, Option.some(mem)))).isTrue();
    }
}

package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// VR8: a submit dedups only when it is a plain build; `--fresh`, `--repeat` and every other kind carry no key. The key's
/// repo is case-insensitive (RULING, a marked guess: GitHub names one repo for `Org/Repo` and `org/repo`, so a key that
/// told them apart would only miss a dedup; the other reading is "case-sensitive", chosen by nobody).
class DedupKeyTest {
    private static Spec spec(String repo, String kind, int repeat, boolean fresh, List<String> ids) {
        return Spec.parse(RawSpec.rawSpec(repo, Raw.SHA, kind, List.of("verify"), List.of(), List.of(), Option.none(), repeat, fresh, ids, false, "host", Option.none()),
                          64 * Raw.GIB)
                   .unwrap();
    }

    @Test
    void aPlainBuild_hasAKey() {
        assertThat(spec("pragmaticalabs/temper", "build", 1, false, List.of()).dedupKey("v1", Option.none()).isPresent()).isTrue();
    }

    @Test
    void fresh_hasNoKey() {
        assertThat(spec("pragmaticalabs/temper", "build", 1, true, List.of()).dedupKey("v1", Option.none()).isPresent()).isFalse();
    }

    @Test
    void repeatAboveOne_hasNoKey() {
        assertThat(spec("pragmaticalabs/temper", "build", 2, false, List.of()).dedupKey("v1", Option.none()).isPresent()).isFalse();
    }

    @Test
    void mutate_hasNoKey() {
        assertThat(spec("pragmaticalabs/temper", "mutate", 1, false, List.of("m1")).dedupKey("v1", Option.none()).isPresent()).isFalse();
    }

    @Test
    void exec_hasNoKey() {
        assertThat(spec("pragmaticalabs/temper", "exec", 1, false, List.of()).dedupKey("v1", Option.none()).isPresent()).isFalse();
    }

    @Test
    void theRepoOfTheKey_isCaseInsensitive() {
        var upper = spec("PragmaticaLabs/Temper", "build", 1, false, List.of()).dedupKey("v1", Option.none()).unwrap();
        var lower = spec("pragmaticalabs/temper", "build", 1, false, List.of()).dedupKey("v1", Option.none()).unwrap();

        assertThat(upper).isEqualTo(lower);
    }

    @Test
    void theAgentVersionOfTheKey_isPartOfIt() {
        var spec = spec("pragmaticalabs/temper", "build", 1, false, List.of());

        assertThat(spec.dedupKey("v1", Option.none()).unwrap()).isNotEqualTo(spec.dedupKey("v2", Option.none()).unwrap());
        assertThat(spec.dedupKey("v1", Option.none()).unwrap()).isEqualTo(spec.dedupKey("v1", Option.none()).unwrap());
    }

    @Test
    void theHostPin_isPartOfTheKey() {
        var spec = spec("pragmaticalabs/temper", "build", 1, false, List.of());
        var unpinned = spec.dedupKey("v1", Option.none()).unwrap();
        var onOne = spec.dedupKey("v1", Option.some("h1")).unwrap();

        assertThat(onOne).isNotEqualTo(unpinned);
        assertThat(onOne).isNotEqualTo(spec.dedupKey("v1", Option.some("h2")).unwrap());
        assertThat(onOne).isEqualTo(spec.dedupKey("v1", Option.some("h1")).unwrap());
    }

    @Test
    void aPinNamedLikeTheAbsenceMarker_isNotTheAbsence() {
        var spec = spec("pragmaticalabs/temper", "build", 1, false, List.of());

        assertThat(spec.dedupKey("v1", Option.some("n")).unwrap()).isNotEqualTo(spec.dedupKey("v1", Option.none()).unwrap());
        assertThat(spec.dedupKey("v1", Option.some("-")).unwrap()).isNotEqualTo(spec.dedupKey("v1", Option.none()).unwrap());
    }
}

package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S11-FINAL: the key is an injective encoding of the normalised spec: two specs that differ after normalisation never share
/// a key. The old key joined the elements of each list with a comma, so an element holding a comma read as two. Through `Spec`
/// only `mutantIds` can hold one (a selection matches `[\w$.*]+(#[\w$*]+)?`, a token or an id with whitespace is refused, so
/// the newline between fields and the space between arguments are unreachable); the encoding does not depend on that.
class DedupKeyIsInjectiveTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static Spec mutate(List<String> ids) {
        return Spec.spec("pragmaticalabs/temper", SHA, JobKind.MUTATE, List.of("verify"), List.of(), List.of(), Option.none(), 1, false, ids, false, NetMode.HOST, Option.none())
                   .unwrap();
    }

    private static DedupKey key(List<String> ids) {
        return DedupKey.dedupKey(mutate(ids), "v1", Option.none());
    }

    private static DedupKey build(List<String> tests, List<String> its) {
        return DedupKey.dedupKey(Spec.spec("pragmaticalabs/temper", SHA, JobKind.BUILD, List.of("verify"), tests, its, Option.none(), 1, false, List.of(), false, NetMode.HOST, Option.none())
                                     .unwrap(),
                                 "v1", Option.none());
    }

    @Test
    void oneIdWithACommaAndTwoIds_haveDifferentKeys() {
        assertThat(key(List.of("a,b"))).isNotEqualTo(key(List.of("a", "b")));
    }

    @Test
    void aCommaMovedAcrossTheBoundaryOfTwoIds_changesTheKey() {
        assertThat(key(List.of("a,b", "c"))).isNotEqualTo(key(List.of("a", "b,c")));
    }

    @Test
    void theControl_sameIdsInAnotherOrder_haveOneKey() {
        assertThat(key(List.of("a,b", "c"))).isEqualTo(key(List.of("c", "a,b")));
    }

    @Test
    void aCharacterMovedAcrossTheBoundaryOfTwoIds_changesTheKey() {
        assertThat(key(List.of("ab", "c"))).isNotEqualTo(key(List.of("a", "bc")));
    }

    @Test
    void aSelectionMovedFromTestsToIts_changesTheKey() {
        assertThat(build(List.of("FooTest"), List.of())).isNotEqualTo(build(List.of(), List.of("FooTest")));
    }

    /// Pins the length of an atom: without it `:` and a colon in an id read as the same boundary (`["1", ":a"]` and `["1:", "a"]`
    /// both flatten to `:2:1::a`).
    @Test
    void aColonMovedAcrossTheBoundaryOfTwoIds_changesTheKey() {
        assertThat(key(List.of("1", ":a"))).isNotEqualTo(key(List.of("1:", "a")));
    }

    /// Pins the `:` after the length: with digits alone `["0", "2002101012"]` and `["1020021010", "2"]` both flatten to
    /// `1210102002101012`, a length run that reads two ways.
    @Test
    void aLengthRunThatReadsTwoWays_changesTheKey() {
        assertThat(key(List.of("0", "2002101012"))).isNotEqualTo(key(List.of("1020021010", "2")));
    }

    private static Result<Spec> exec(List<String> args) {
        return Spec.spec("pragmaticalabs/temper", SHA, JobKind.EXEC, args, List.of(), List.of(), Option.none(), 1, false, List.of(), false, NetMode.HOST, Option.none());
    }

    /// The old key joined `args` with a space, so `[]` and `[""]` (or a token holding a space) read alike. `Spec` refuses a token
    /// with whitespace and a token the argument table does not classify, which is why this is no live collision today; the
    /// encoding does not rely on it. Either the spec with the empty token is refused or its key differs.
    @Test
    void anEmptyArgument_isRefusedOrHasItsOwnKey() {
        var withEmpty = exec(List.of(""));

        assertThat(withEmpty.isFailure() || !DedupKey.dedupKey(withEmpty.unwrap(), "v1", Option.none()).equals(DedupKey.dedupKey(exec(List.of()).unwrap(), "v1", Option.none()))).isTrue();
    }
}

package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// MU4's denominator is the spec's mutant ids, so a mutate spec lists at least one, distinct, whitespace-free id, and no other
/// kind lists any. The one reading (`Spec.parse`) and the one typed factory (`Spec.spec`) agree.
class MutantIdsFitTest {
    private static boolean malformed(RawSpec raw) {
        return Spec.parse(raw, 64 * Raw.GIB).fold(cause -> cause instanceof SpecError.Malformed, spec -> false);
    }

    private static RawSpec of(String kind, List<String> ids) {
        return RawSpec.rawSpec("pragmaticalabs/temper", Raw.SHA, kind, kind.equals("mutate") ? List.of() : List.of("verify"), List.of(), List.of(), Option.none(), 1, false, ids, false, "host", Option.none());
    }

    @Test
    void aMutateSpecWithDistinctIds_isAccepted() {
        assertThat(Spec.parse(Raw.mutate(List.of("m1", "m2")), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @Test
    void aMutateSpecWithoutIds_isMalformed() {
        assertThat(malformed(Raw.mutate(List.of()))).isTrue();
    }

    @Test
    void aMutateSpecWithADuplicateId_isMalformed() {
        assertThat(malformed(Raw.mutate(List.of("m1", "m2", "m1")))).isTrue();
    }

    @Test
    void aMutateSpecWithABlankId_isMalformed() {
        assertThat(malformed(Raw.mutate(List.of("m1", "")))).isTrue();
        assertThat(malformed(Raw.mutate(List.of("m1", "  ")))).isTrue();
    }

    /// L1: "an argument with whitespace" is refused everywhere the spec carries text, mutant ids included.
    @ParameterizedTest
    @ValueSource(strings = {"m 1", "m\t1", "m\n1", "m1 "})
    void aMutantIdWithWhitespace_isNotAccepted(String id) {
        assertThat(Spec.parse(Raw.mutate(List.of(id)), 64 * Raw.GIB).isFailure()).as("'" + id + "'").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"build", "exec"})
    void anotherKindWithIds_isMalformed(String kind) {
        assertThat(malformed(of(kind, List.of("m1")))).as(kind).isTrue();
    }

    @Test
    void theTypedFactory_followsTheSameRule() {
        var args = List.<String>of();

        assertThat(Spec.spec("pragmaticalabs/temper", Raw.SHA, JobKind.MUTATE, args, args, args, Option.none(), 1, false, List.of(), false, NetMode.HOST, Option.none()).isFailure()).isTrue();
        assertThat(Spec.spec("pragmaticalabs/temper", Raw.SHA, JobKind.BUILD, args, args, args, Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.none()).isFailure()).isTrue();
        assertThat(Spec.spec("pragmaticalabs/temper", Raw.SHA, JobKind.MUTATE, args, args, args, Option.none(), 1, false, List.of("m1"), false, NetMode.HOST, Option.none()).isSuccess()).isTrue();
    }
}

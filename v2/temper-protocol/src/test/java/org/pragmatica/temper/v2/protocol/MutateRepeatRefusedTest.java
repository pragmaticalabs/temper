package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// #524: a mutate run builds the control and each mutant once, so a `--repeat` on it would claim evidence the run does not hold. `Spec.parse`,
/// the one reader the CLI and the controller share, refuses it as malformed and names the flag; a build still takes any positive repeat.
class MutateRepeatRefusedTest {
    private static RawSpec of(String kind, int repeat) {
        return RawSpec.rawSpec("pragmaticalabs/temper",
                               Raw.SHA,
                               kind,
                               kind.equals("mutate") ? List.of() : List.of("verify"),
                               List.of(),
                               List.of(),
                               Option.none(),
                               repeat,
                               false,
                               kind.equals("mutate") ? List.of("m1") : List.of(),
                               false,
                               "host",
                               Option.none());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 5, 10})
    void aMutateSpecWithRepeatAboveOne_isMalformed_namingRepeat(int repeat) {
        var failure = Spec.parse(of("mutate", repeat), 64 * Raw.GIB);

        assertThat(failure.isFailure()).as("repeat " + repeat).isTrue();
        failure.onFailure(cause -> assertThat(cause).isInstanceOf(SpecError.Malformed.class));
        failure.onFailure(cause -> assertThat(cause.message()).contains("repeat"));
    }

    @Test
    void aMutateSpecWithRepeatOne_isAccepted() {
        assertThat(Spec.parse(of("mutate", 1), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @Test
    void aBuildSpecWithRepeat_isStillAccepted() {
        assertThat(Spec.parse(of("build", 5), 64 * Raw.GIB).isSuccess()).isTrue();
    }
}

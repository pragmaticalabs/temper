package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.controller.Fixtures.*;

/// #576: same shape = same repository (without case), kind, arguments and test filter.
class ShapeKeyCoreTest {
    private static final List<String> ARGS = List.of("-pl", "a,b", "verify");

    @Test
    void theRepositoryIsReadWithoutCase() {
        assertThat(key("Pragmaticalabs/Temper", "build", ARGS)).isEqualTo(key("pragmaticalabs/temper", "build", ARGS));
        assertThat(key("pragmaticalabs/other", "build", ARGS)).isNotEqualTo(key("pragmaticalabs/temper", "build", ARGS));
    }

    @Test
    void theModulesInAnotherOrder_areTheSameShape() {
        assertThat(key(ARGS)).isEqualTo(key(List.of("-pl", "b,a", "verify")));
        assertThat(key(ARGS)).isEqualTo(key(List.of("--projects=b,a", "verify")));
    }

    @Test
    void oneModuleMore_isAnotherShape() {
        assertThat(key(ARGS)).isNotEqualTo(key(List.of("-pl", "a,b,c", "verify")));
    }

    @Test
    void anotherArgument_isAnotherShape() {
        assertThat(key(ARGS)).isNotEqualTo(key(List.of("-pl", "a,b", "-am", "verify")));
    }

    @Test
    void anotherKind_isAnotherShape() {
        assertThat(key("pragmaticalabs/temper", "build", ARGS)).isNotEqualTo(key("pragmaticalabs/temper", "exec", ARGS));
    }

    @Test
    void theTestFilter_isPartOfTheShape_inAnyOrder() {
        var tests = shape("pragmaticalabs/temper", "build", ARGS, List.of("ATest", "BTest"), List.of());

        assertThat(tests).isEqualTo(shape("pragmaticalabs/temper", "build", ARGS, List.of("BTest", "ATest"), List.of()));
        assertThat(tests).isNotEqualTo(key(ARGS));
        assertThat(tests).isNotEqualTo(shape("pragmaticalabs/temper", "build", ARGS, List.of(), List.of("ATest", "BTest")));
        assertThat(shape("pragmaticalabs/temper", "build", ARGS, List.of(), List.of("AIT"))).isNotEqualTo(key(ARGS));
    }

    private static ShapeKey key(List<String> args) {
        return key("pragmaticalabs/temper", "build", args);
    }

    private static ShapeKey key(String repo, String kind, List<String> args) {
        return shape(repo, kind, args, List.of(), List.of());
    }

    private static ShapeKey shape(String repo, String kind, List<String> args, List<String> tests, List<String> its) {
        return ShapeKey.shapeKey(spec(repo, kind, args, tests, its));
    }

    private static Spec spec(String repo, String kind, List<String> args, List<String> tests, List<String> its) {
        return Spec.parse(RawSpec.rawSpec(repo, SHA, kind, args, tests, its, Option.none(), 1, false, List.of(), false, "host",
                                          Option.none()),
                          64 * GIB)
                   .unwrap();
    }
}

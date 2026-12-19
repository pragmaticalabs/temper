package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// VR2/VR4: a selection is per plugin. `tests` become `-Dtest` with surefire's failIfNoSpecifiedTests flag, `its` become
/// `-Dit.test` with failsafe's; a plugin with no entries gets neither. The Spec is the only writer of those arguments.
class PerPluginSelectionTest {
    private static Spec parse(List<String> tests, List<String> its) {
        return Spec.parse(Raw.build(List.of("verify"), tests, its, Option.none()), 64 * Raw.GIB).unwrap();
    }

    @Test
    void testsAndIts_eachGetTheirOwnPluginFlags() {
        var spec = parse(List.of("FooTest", "BarTest#bazOk"), List.of("QuxIT"));

        assertThat(spec.mavenArguments()).containsExactly("verify",
                                                          "-Dtest=FooTest,BarTest#bazOk",
                                                          "-Dsurefire.failIfNoSpecifiedTests=false",
                                                          "-Dit.test=QuxIT",
                                                          "-Dfailsafe.failIfNoSpecifiedTests=false");
    }

    @Test
    void onlyTests_noFailsafeFlags() {
        assertThat(parse(List.of("FooTest"), List.of()).mavenArguments()).containsExactly("verify",
                                                                                           "-Dtest=FooTest",
                                                                                           "-Dsurefire.failIfNoSpecifiedTests=false");
    }

    @Test
    void onlyIts_noSurefireFlags() {
        assertThat(parse(List.of(), List.of("QuxIT")).mavenArguments()).containsExactly("verify",
                                                                                         "-Dit.test=QuxIT",
                                                                                         "-Dfailsafe.failIfNoSpecifiedTests=false");
    }

    @Test
    void noSelection_noSelectionArguments() {
        assertThat(parse(List.of(), List.of()).mavenArguments()).containsExactly("verify");
    }

    @Test
    void selectionOrder_isNotMeaning_forTheDedupKey() {
        var one = parse(List.of("A", "B"), List.of()).dedupKey("v1", Option.none()).unwrap();
        var two = parse(List.of("B", "A", "A"), List.of()).dedupKey("v1", Option.none()).unwrap();

        assertThat(one).isEqualTo(two);
        assertThat(parse(List.of("A"), List.of()).dedupKey("v2", Option.none()).unwrap()).isNotEqualTo(parse(List.of("A"), List.of()).dedupKey("v1", Option.none()).unwrap());
    }
}

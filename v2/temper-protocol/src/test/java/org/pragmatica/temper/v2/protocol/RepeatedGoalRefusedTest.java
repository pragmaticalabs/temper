package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import static org.assertj.core.api.Assertions.assertThat;

/// VR4: the same test goal twice is refused (a repeated goal runs the suite twice and double-counts).
class RepeatedGoalRefusedTest {
    @Test
    void sameTestGoalTwice_isRefused() {
        var result = Spec.parse(Raw.build(List.of("verify", "-Pfast", "verify")), 64 * Raw.GIB);

        assertThat(result.isFailure()).isTrue();
        assertThat(((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason()).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
    }

    @Test
    void repeatedNonTestGoal_isAccepted() {
        assertThat(Spec.parse(Raw.build(List.of("clean", "clean", "verify")), 64 * Raw.GIB).isSuccess()).isTrue();
    }

    @Test
    void anArgumentWithWhitespace_isRefused() {
        var result = Spec.parse(Raw.build(List.of("verify -DskipITs")), 64 * Raw.GIB);

        assertThat(((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason()).isEqualTo(RefusalReason.WHITESPACE_ARGUMENT);
    }

    private static RefusalReason reasonOf(RawSpec raw) {
        var result = Spec.parse(raw, 64 * Raw.GIB);
        assertThat(result.isFailure()).isTrue();
        return ((SpecError.Refused) result.fold(cause -> cause, spec -> null)).reason();
    }

    /// sp_g_*: each of the eight test goals, twice.
    @ParameterizedTest
    @ValueSource(strings = {"test", "package", "verify", "install", "integration-test", "surefire:test", "failsafe:integration-test", "failsafe:verify"})
    void everyTestGoalTwice_isRefused(String goal) {
        assertThat(reasonOf(Raw.build(List.of(goal, "-Pfast", goal)))).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
    }

    /// L4: the same goal in a different spelling is the same goal (plugin prefix, groupId:artifactId, with a version).
    @ParameterizedTest
    @ValueSource(strings = {"org.apache.maven.plugins:maven-surefire-plugin:test",
                            "org.apache.maven.plugins:maven-surefire-plugin:3.5.4:test",
                            "org.apache.maven.plugins:maven-failsafe-plugin:integration-test",
                            "org.apache.maven.plugins:maven-failsafe-plugin:verify"})
    void aFullyQualifiedGoalTwice_isRefused(String goal) {
        assertThat(reasonOf(Raw.build(List.of(goal, goal)))).as(goal).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
    }

    @Test
    void thePrefixAndTheQualifiedSpellingOfOneGoal_areRefused() {
        assertThat(reasonOf(Raw.build(List.of("surefire:test", "org.apache.maven.plugins:maven-surefire-plugin:test")))).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
        assertThat(reasonOf(Raw.build(List.of("failsafe:verify", "org.apache.maven.plugins:maven-failsafe-plugin:3.5.4:verify")))).isEqualTo(RefusalReason.REPEATED_TEST_GOAL);
    }

    /// sp_ws: any whitespace is refused, not only a space: a tab and a newline split an argument as surely, in `args`, `tests`
    /// and `its`.
    @ParameterizedTest
    @ValueSource(strings = {"\t", "\n", "\r", "\u000b", "\f"})
    void anArgumentWithAnyWhitespace_isRefused(String whitespace) {
        assertThat(reasonOf(Raw.build(List.of("verify" + whitespace + "-DskipITs")))).isEqualTo(RefusalReason.WHITESPACE_ARGUMENT);
        assertThat(reasonOf(Raw.build(List.of("verify"), List.of("Foo" + whitespace + "Test"), List.of(), Option.none()))).isEqualTo(RefusalReason.WHITESPACE_ARGUMENT);
        assertThat(reasonOf(Raw.build(List.of("verify"), List.of(), List.of("Foo" + whitespace + "IT"), Option.none()))).isEqualTo(RefusalReason.WHITESPACE_ARGUMENT);
    }
}

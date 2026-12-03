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

/// VR4, M1: every Maven spelling that selects tests (`test`, `it.test`) or redirects the local repository (`maven.repo.local`)
/// is refused, whatever its form: `-Dname=value`, `-Dname`, `-D name=value` and `-D name` as two arguments, `--define=name=value`,
/// `--define=name`, `--define name=value`, `--define name` as two arguments. The selection is read structurally (the property
/// name), never by the prefix of one argument.
class MavenSpellingsRefusedTest {
    private static List<List<String>> spellings(String name) {
        var value = name.equals("maven.repo.local") ? "/x" : "FooTest";
        var all = new ArrayList<List<String>>();
        all.add(List.of("-D" + name + "=" + value));
        all.add(List.of("-D" + name));
        all.add(List.of("-D" + name + "="));
        all.add(List.of("-D", name + "=" + value));
        all.add(List.of("-D", name));
        all.add(List.of("--define=" + name + "=" + value));
        all.add(List.of("--define=" + name));
        all.add(List.of("--define", name + "=" + value));
        all.add(List.of("--define", name));
        return all;
    }

    static Stream<List<String>> selectorSpellings() {
        return Stream.of("test", "it.test").flatMap(name -> spellings(name).stream());
    }

    static Stream<List<String>> repoLocalSpellings() {
        return spellings("maven.repo.local").stream();
    }

    private static RefusalReason reasonOf(List<String> spelling) {
        var args = new ArrayList<String>(List.of("clean"));
        args.addAll(spelling);
        args.add("verify");
        var failure = Spec.parse(Raw.build(args), 64 * Raw.GIB).fold(cause -> cause, spec -> null);
        assertThat(failure).as(spelling.toString()).isInstanceOf(SpecError.Refused.class);
        return ((SpecError.Refused) failure).reason();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("selectorSpellings")
    void everySpellingOfATestSelector_isRefusedAsRawSelector(List<String> spelling) {
        assertThat(reasonOf(spelling)).as(spelling.toString()).isEqualTo(RefusalReason.RAW_SELECTOR);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("repoLocalSpellings")
    void everySpellingOfARepoLocal_isRefusedAsRawRepoLocal(List<String> spelling) {
        assertThat(reasonOf(spelling)).as(spelling.toString()).isEqualTo(RefusalReason.RAW_REPO_LOCAL);
    }

    /// Controls: a property that merely begins like a selector, or `-D` of something else, is not a selection.
    @Test
    void otherProperties_areAccepted() {
        for (var args : List.of(List.of("verify", "-DskipITs"),
                                List.of("verify", "-D", "skipITs=true"),
                                List.of("verify", "--define=maven.test.skip=false"),
                                List.of("verify", "--define", "testcontainers.reuse.enable=true"),
                                List.of("verify", "-Dtestcontainers.reuse.enable=true"))) {
            assertThat(Spec.parse(Raw.build(args), 64 * Raw.GIB).isSuccess()).as(args.toString()).isTrue();
        }
    }
}

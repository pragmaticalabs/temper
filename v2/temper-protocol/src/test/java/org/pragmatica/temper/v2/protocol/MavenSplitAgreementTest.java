package org.pragmatica.temper.v2.protocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.spec.SpecError;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// Round 4, item 1, host agreement: `s1-mvn-split-oracle.txt` is the output of `s1-mvn-split-probe.sh` (real Maven 3.9.12 in the
/// runner image, offline, on cloudbb-9): per argument list, how Maven split it. The classifier reads each list and must agree: the
/// same define value, the same project list, the same settings file; and a list Maven refused or ran nothing for is refused.
class MavenSplitAgreementTest {
    private static final Pattern LINE = Pattern.compile("^\\[(.*)] -> (.*) \\| (.*)$");
    private static final String DEFAULT_REPO = "Using local repository at /root/.m2/repository";

    private record Line(List<String> args, String outcome, String repo) {
        @Override
        public String toString() {
            return args + " -> " + outcome;
        }
    }

    static Stream<Line> lines() throws IOException {
        try (var in = MavenSplitAgreementTest.class.getResourceAsStream("/s1-mvn-split-oracle.txt")) {
            assertThat(in).as("the oracle resource").isNotNull();

            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                                                                        .map(LINE::matcher)
                                                                        .filter(java.util.regex.Matcher::matches)
                                                                        .map(m -> new Line(Arrays.asList(m.group(1)
                                                                                                          .split(" ")),
                                                                                           m.group(2),
                                                                                           m.group(3)))
                                                                        .toList()
                                                                        .stream();
        }
    }

    private static List<String> split(Arguments arguments, MavenOption row) {
        return arguments.options()
                        .stream()
                        .filter(a -> a.option() == row)
                        .map(a -> a.value()
                                   .or("<none>"))
                        .toList();
    }

    private static String refusal(List<String> args) {
        return Spec.parse(Raw.build(args),
                          64 * Raw.GIB)
                   .fold(cause -> cause instanceof SpecError.Refused refused
                                  ? refused.reason()
                                           .text()
                                  : "other",
                         spec -> "accepted");
    }

    @Test
    void theOracleHasFourteenLines() throws IOException {
        assertThat(lines().count()).isEqualTo(14);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lines")
    void theClassifier_splitsEveryLineAsMavenDid(Line line) {
        var arguments = Arguments.arguments(line.args());
        var hasPhase = line.args().get(line.args().size() - 1).equals("validate");

        if (line.outcome().startsWith("Unrecognized option")) {
            assertThat(arguments.allClassified()).as(line.toString()).isFalse();
            assertThat(refusal(line.args())).as(line.toString()).isEqualTo("unknown-argument");

            return;
        }

        assertThat(arguments.allClassified()).as(line.toString()).isTrue();
        if (line.repo().startsWith("Using local repository at ") && !line.repo().equals(DEFAULT_REPO)) {
            var repo = line.repo().substring("Using local repository at ".length());

            assertThat(split(arguments, MavenOption.DEFINE)).as(line.toString())
                      .containsExactly("maven.repo.local=" + repo);
            assertThat(refusal(line.args())).as(line.toString()).isEqualTo("raw-repo-local");
        }

        if (line.outcome().startsWith("Could not find the selected project in the reactor: ")) {
            assertThat(split(arguments, MavenOption.PROJECTS)).as(line.toString())
                      .containsExactly(line.outcome()
                                           .substring("Could not find the selected project in the reactor: ".length()));
        }

        if (line.outcome().startsWith("settings file does not exist: /tmp/p/")) {
            assertThat(split(arguments, MavenOption.SETTINGS)).as(line.toString()).containsExactly("verify");
        }

        if (line.args().contains("-pl") && line.args().contains("m")) {
            assertThat(split(arguments, MavenOption.PROJECTS)).as(line.toString()).containsExactly("m");
        }

        if (!hasPhase) {
            assertThat(refusal(line.args())).as(line.toString()).isEqualTo("no-phase-or-goal");
        }
    }

    @Test
    void theRefusalReasonOfNoPhase_isNamed() {
        assertThat(Stream.of(RefusalReason.values()).map(RefusalReason::text)).contains("no-phase-or-goal");
    }
}

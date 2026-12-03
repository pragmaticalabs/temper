package org.pragmatica.temper.v2.protocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// Round 4, item 1, the other nine value rows (`-b`, `--color`, `-emp`, `-ep`, `-f`, `-gs`, `-gt`, `-l`, `-t`): `s1-mvn-split-oracle3.txt`
/// is real Maven 3.9.12 in the runner image. With the two other oracles every one of the 15 value rows is read against Maven. The
/// follow-up block of the file (after its `# follow-up` line) says what Maven did with the ambiguous lines: the value was `zz` for
/// `-b`, `zz.xml` for `-f`, `/tmp/zz.log` for `-l`, `x` for `-emp` and `-ep`; the attached form of a two-letter row is refused
/// (`-gszz.xml` is an unrecognized option, `-empx` and `-epx` ran a build and failed).
class MavenSplitAllRowsTest {
    private static final Pattern LINE = Pattern.compile("^\\[(.*)] -> .*$");

    private static final Map<String, MavenOption> HEADS = Map.ofEntries(Map.entry("-b", MavenOption.BUILDER),
                                                                        Map.entry("--builder", MavenOption.BUILDER),
                                                                        Map.entry("--color", MavenOption.COLOR),
                                                                        Map.entry("-emp",
                                                                                  MavenOption.ENCRYPT_MASTER_PASSWORD),
                                                                        Map.entry("--encrypt-master-password",
                                                                                  MavenOption.ENCRYPT_MASTER_PASSWORD),
                                                                        Map.entry("-ep", MavenOption.ENCRYPT_PASSWORD),
                                                                        Map.entry("--encrypt-password",
                                                                                  MavenOption.ENCRYPT_PASSWORD),
                                                                        Map.entry("-f", MavenOption.FILE),
                                                                        Map.entry("--file", MavenOption.FILE),
                                                                        Map.entry("-gs", MavenOption.GLOBAL_SETTINGS),
                                                                        Map.entry("--global-settings",
                                                                                  MavenOption.GLOBAL_SETTINGS),
                                                                        Map.entry("-gt", MavenOption.GLOBAL_TOOLCHAINS),
                                                                        Map.entry("--global-toolchains",
                                                                                  MavenOption.GLOBAL_TOOLCHAINS),
                                                                        Map.entry("-l", MavenOption.LOG_FILE),
                                                                        Map.entry("--log-file", MavenOption.LOG_FILE),
                                                                        Map.entry("-t", MavenOption.TOOLCHAINS),
                                                                        Map.entry("--toolchains", MavenOption.TOOLCHAINS));

    private static final List<String> MAVEN_RAN_AND_FAILED = List.of("-empx", "-epx");

    private record Line(List<String> args, String outcome) {
        @Override
        public String toString() {
            return args + " -> " + outcome;
        }
    }

    static Stream<Line> lines() {
        try (var in = MavenSplitAllRowsTest.class.getResourceAsStream("/s1-mvn-split-oracle3.txt")) {
            assertThat(in).isNotNull();
            var all = new ArrayList<Line>();

            for (var text : new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                if (text.startsWith("# follow-up")) {
                    break;
                }

                var matcher = LINE.matcher(text);

                if (matcher.matches()) {
                    all.add(new Line(List.of(matcher.group(1).split(" ")),
                                     text.substring(text.indexOf("] -> ") + 5)));
                }
            }

            return all.stream();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /// The row of the line, and its value as the line is written: the longest head the first token starts with, then `=` or nothing
    /// (a following token, or the rest of the token) is stripped.
    private static Map.Entry<MavenOption, String> expected(List<String> args) {
        var token = args.get(0);
        var head = HEADS.keySet()
                        .stream()
                        .filter(token::startsWith)
                        .max(java.util.Comparator.comparingInt(String::length))
                        .orElseThrow();
        var rest = token.substring(head.length());

        return Map.entry(HEADS.get(head),
                         rest.isEmpty()
                         ? args.get(1)
                         : rest.startsWith("=")
                           ? rest.substring(1)
                           : rest);
    }

    private static boolean mavenRefused(Line line) {
        return line.outcome()
                   .startsWith("Unrecognized option") || MAVEN_RAN_AND_FAILED.contains(line.args().get(0));
    }

    @Test
    void theOracleHasFortyThreeLines() {
        assertThat(lines().count()).isEqualTo(43);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("lines")
    void theClassifier_readsEveryLineAsMavenDid(Line line) {
        var arguments = Arguments.arguments(line.args());

        if (mavenRefused(line)) {
            assertThat(arguments.allClassified()).as(line.toString()).isFalse();

            return;
        }

        var expected = expected(line.args());

        assertThat(arguments.allClassified()).as(line.toString()).isTrue();
        assertThat(arguments.options().stream().map(a -> a.option() + "=" + a.value()
                                                                             .or("<none>")).toList()).as(line.toString())
                  .containsExactly(expected.getKey() + "=" + expected.getValue());
        assertThat(Spec.parse(Raw.build(line.args()),
                              64 * Raw.GIB).isSuccess()).as(line.toString())
                  .isEqualTo(line.args().get(line.args().size() - 1).equals("validate"));
    }

    @Test
    void everyValueTakingRow_isReadAgainstMaven() {
        var covered = new ArrayList<>(HEADS.values());

        covered.addAll(List.of(MavenOption.DEFINE,
                               MavenOption.PROJECTS,
                               MavenOption.THREADS,
                               MavenOption.ACTIVATE_PROFILES,
                               MavenOption.RESUME_FROM,
                               MavenOption.SETTINGS));
        assertThat(covered.stream().distinct().toList()).containsExactlyInAnyOrder(Stream.of(MavenOption.values())
                                                                                         .filter(MavenOption::takesValue)
                                                                                         .toArray(MavenOption[]::new));
    }
}

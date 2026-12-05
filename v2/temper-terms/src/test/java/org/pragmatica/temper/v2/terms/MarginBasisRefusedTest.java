package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Refusal reason terms-m (83, G3 §2-4 N9): a margined term (L, S, P, reserve: D's "Margin" column is m) whose basis lacks
/// m=<v>, or whose <v> differs from m.value, is a wrong file, refused at parse time by every file reader.
/// An m that cannot be carried as whole parts per million, or is negative or not finite, is refused the same way.
class MarginBasisRefusedTest {
    private static final List<String> FILE_READERS = List.of("check", "get L", "derive q", "get m_ppm");

    static Stream<Arguments> marginedTerms() {
        return Fixtures.MARGINED.stream().flatMap(t -> Stream.of(Arguments.of(t, "no m"), Arguments.of(t, "other m"), Arguments.of(t, "m not a number")));
    }

    @ParameterizedTest(name = "{0}: basis with {1}")
    @MethodSource("marginedTerms")
    void marginedTermWithAWrongBasis_isRefused83TermsM(String term, String kind, @TempDir Path dir) {
        var basis = switch (kind) {
            case "no m" -> "basis = \"C5 day peak\"";
            case "other m" -> "basis = \"C5 day peak, m=0.3\"";
            default -> "basis = \"C5 day peak, m=quarter\"";
        };
        var terms = Fixtures.write(dir, "terms", Fixtures.setField(Fixtures.CONTROLLER, "terms." + term, "basis", basis));
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : FILE_READERS) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-m", term + " / " + command);
        }
    }

    @ParameterizedTest(name = "m.value {0}")
    @MethodSource("unusableMargins")
    void unusableMargin_isRefused83TermsM(String value, @TempDir Path dir) {
        var text = Fixtures.replace(Fixtures.CONTROLLER, "m=0.25", "m=" + value).replace("value = 0.25", "value = " + value);
        var terms = Fixtures.write(dir, "terms", text);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : FILE_READERS) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-m", value + " / " + command);
        }
    }

    static Stream<String> unusableMargins() {
        return Stream.of("-0.25", "nan", "inf", "0.1234567", "0.0000001");
    }

    @Test
    void marginWrittenAnotherWay_butNumericallyEqual_isAccepted(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.setField(Fixtures.CONTROLLER, "terms.L", "basis", "basis = \"C5 day peak (m=0.250)\""));
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.oneInteger(Commands.run("derive q", terms, meminfo), "derive q");
        assertThat(Commands.run("get L", terms, meminfo).stdout()).isEqualTo("8589934592\n");
    }
}

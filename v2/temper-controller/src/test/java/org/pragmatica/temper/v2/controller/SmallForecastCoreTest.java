package org.pragmatica.temper.v2.controller;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// The forecast of a small job: the median of the shape when there is one, the spec when there is none, and never for a large or exclusive one.
class SmallForecastCoreTest {
    private static final long GIB = 1L<< 30;

    private static Spec spec(String kind, String args, String tests, String its, boolean exclusive) {
        return Spec.parse(RawSpec.rawSpec("pragmaticalabs/temper", "0123456789abcdef0123456789abcdef01234567", kind, words(args, " "),
                                          words(tests, ","), words(its, ","), Option.some(4), 1, false,
                                          "mutate".equals(kind) ? List.of("m1") : List.of(), exclusive, "host", Option.none()),
                          64 * GIB)
                   .unwrap();
    }

    private static List<String> words(String text, String separator) {
        return text.isEmpty()
               ? List.of()
               : List.of(text.split(separator));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "build  | verify              | ''      | ''  | false | 4 | 299.5 | true",
        "build  | verify              | ''      | ''  | false | 6 | 299   | true",
        "build  | verify              | ''      | ''  | false | 7 | 1     | false",
        "build  | verify              | ''      | ''  | false | 4 | 300   | false",
        "build  | test-compile        | ''      | ''  | true  | 4 | 1     | false",
        "build  | test-compile        | ''      | ''  | false | 4 | 301   | false",
        "exec   | compile             | ''      | ''  | false | 4 | 1     | false",
        "build  | test-compile        | ''      | ''  | false | 4 | none  | true",
        "build  | -q -pl a test-compile | ''    | ''  | false | 4 | none  | true",
        "build  | clean test-compile  | ''      | ''  | false | 4 | none  | false",
        "build  | verify              | ''      | ''  | false | 4 | none  | false",
        "build  | verify              | A       | ''  | false | 4 | none  | true",
        "build  | verify              | A,B,C   | ''  | false | 4 | none  | true",
        "build  | verify              | A,B,C,D | ''  | false | 4 | none  | false",
        "build  | verify              | A       | BIT | false | 4 | none  | false",
        "mutate | verify              | A       | ''  | false | 4 | none  | false",
        "mutate | verify              | A       | ''  | false | 4 | 10    | true"})
    void theRule(String kind, String args, String tests, String its, boolean exclusive, int gib, String median, boolean small) {
        var seconds = "none".equals(median)
                      ? Option.<Double>none()
                      : Option.some(Double.parseDouble(median));

        assertThat(SmallForecast.small(spec(kind, args, tests, its, exclusive), gib * GIB, seconds)).isEqualTo(small);
    }
}

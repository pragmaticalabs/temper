package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;


/// Round 4, item 1 (M1): ONE split reads every option token as (option, value) the way Maven's command-line parser does. Every row
/// of the table that takes a value is written in every form the reference (`s1-mvn-split-oracle.txt`, Maven 3.9.12) shows Maven
/// accepts, and each is split to the same (row, value): `-O value`, `-O=value`, `--long value`, `--long=value`, and `-Ovalue` for
/// the one-letter rows only (the reference refuses `-plzz`, the attached form of a two-letter row).
class OptionSplitTest {
    private record Case(MavenOption row, List<String> tokens, boolean accepted) {
        @Override
        public String toString() {
            return row + " " + tokens + (accepted
                                         ? ""
                                         : " (refused)");
        }
    }

    private static String valueOf(MavenOption row) {
        return row == MavenOption.DEFINE
               ? "n=v1"
               : "v1";
    }

    static Stream<Case> forms() {
        var all = new ArrayList<Case>();

        for (var row : MavenOption.values()) {
            if (!row.takesValue()) {
                continue;
            }

            var value = valueOf(row);

            all.add(new Case(row,
                             List.of("--" + row.longForm(), value),
                             true));
            all.add(new Case(row,
                             List.of("--" + row.longForm() + "=" + value),
                             true));
            row.shortForm()
               .onPresent(form -> {
                              all.add(new Case(row,
                                               List.of("-" + form, value),
                                               true));
                              all.add(new Case(row,
                                               List.of("-" + form + "=" + value),
                                               true));
                              all.add(new Case(row,
                                               List.of("-" + form + value),
                                               form.length() == 1));
                          });
        }

        return all.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    void everyValueTakingRow_inEveryForm_splitsToTheSameRowAndValue(Case form) {
        var tokens = new ArrayList<>(form.tokens());

        tokens.add("verify");
        var arguments = Arguments.arguments(tokens);

        if (form.accepted()) {
            assertThat(arguments.unclassified()).as(form.toString()).isEmpty();
            assertThat(arguments.options().stream().map(a -> a.option() + "=" + a.value()
                                                                                 .or("<none>")).toList()).as(form.toString())
                      .containsExactly(form.row() + "=" + valueOf(form.row()));
            assertThat(arguments.phases()).as(form.toString()).containsExactly("verify");
        } else {
            assertThat(arguments.allClassified()).as(form.toString()).isFalse();
        }
    }

    @Test
    void theTableHasFifteenValueTakingRows() {
        assertThat(Stream.of(MavenOption.values()).filter(MavenOption::takesValue).count()).isEqualTo(15);
    }
}

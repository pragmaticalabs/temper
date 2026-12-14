package org.pragmatica.temper.v2.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 3, item 1: the one table of Maven's command-line options. Its source is the `mvn --help` of Maven 3.9.12, the version of
/// the build runner image (temper-worker/src/main/resources/runner/Dockerfile on branch v1-archive): 41 option rows, 15 of them with an `<arg>`. A
/// change to the table is a change of the pinned Maven, and this pin turns red until it is made on purpose.
class MavenOptionTableTest {
    @Test
    void theTable_isMaven3_9_12sHelp_41RowsOf15WithAnArgument() {
        assertThat(MavenOption.values()).hasSize(41);
        assertThat(Arrays.stream(MavenOption.values()).filter(MavenOption::takesValue).count()).isEqualTo(15);
    }

    @Test
    void everyRow_hasItsOwnSpellings() {
        var spellings = new ArrayList<String>();
        for (var option : MavenOption.values()) {
            spellings.add("--" + option.longForm());
            option.shortForm().onPresent(form -> spellings.add("-" + form));
        }
        assertThat(spellings).doesNotHaveDuplicates();
    }

    /// Each spelling of each row classifies: an option with no value alone, an option with one followed by its value, the long
    /// form also with the value attached (`--projects=m`).
    @Test
    void everySpellingOfEveryRow_isClassified() {
        for (var option : MavenOption.values()) {
            var spellings = new ArrayList<String>(List.of("--" + option.longForm()));
            option.shortForm().onPresent(form -> spellings.add("-" + form));
            for (var spelling : spellings) {
                var args = option.takesValue() ? List.of(spelling, "v") : List.of(spelling);
                assertThat(Arguments.arguments(args).allClassified()).as(args.toString()).isTrue();
            }
            if (option.takesValue()) {
                assertThat(Arguments.arguments(List.of("--" + option.longForm() + "=v")).allClassified()).as(option.toString()).isTrue();
                assertThat(Arguments.arguments(List.of("--" + option.longForm())).allClassified()).as(option + " without its value").isFalse();
            }
        }
    }

    /// The table is read, not remembered: a spelling that is no row is not classified, whatever it is a prefix or a form of.
    @Test
    void aSpellingThatIsNoRow_isNotClassified() {
        for (var token : List.of("--d", "--de", "--def", "--defin", "--unknown", "-Bq", "-", "--", "--debug=1", "-plm", "-x")) {
            assertThat(Arguments.arguments(List.of(token)).allClassified()).as(token).isFalse();
        }
    }

    /// A short row followed by `=` is that row with its value, as Maven reads `-pl=zz` (s1-mvn-split-oracle.txt), while the attached
    /// form of a two-letter row (`-plzz`) is none.
    @Test
    void aShortRowWithEquals_isClassified_butItsAttachedFormIsNot() {
        assertThat(Arguments.arguments(List.of("-pl=m")).allClassified()).isTrue();
        assertThat(Arguments.arguments(List.of("-plm")).allClassified()).isFalse();
    }
}

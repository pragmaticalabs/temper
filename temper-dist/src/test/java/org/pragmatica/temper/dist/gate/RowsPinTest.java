package org.pragmatica.temper.dist.gate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S0 G3: the gate's data files are byte copies of the frozen design (design-v2-r13j, `rows/`), `<T>`, `<A>`, `<D>` kept for the
/// installer (G5) to substitute. The pins are the frozen copies' md5; a repository edit of either file is a design change and must
/// move the pin in the same commit, with the frozen round it came from.
///
/// `hosts.map` has no frozen copy: the design says it is generated from `entry-points.rows` (§13.4.7), so its pin is the md5 of that
/// generation, and [#hostsMap_isTheGenerationOfEntryPointsRows] holds the file to the generator.
class RowsPinTest {
    static final String HOST_GATES_ROWS_MD5 = "142fda069f02862a712236c73429c522";
    static final String ENTRY_POINTS_ROWS_MD5 = "e4ee9c38adbbb7567fabc250874aa1ed";
    static final String HOST_STEPS_ROWS_MD5 = "51a0d2046621c6c7f50942260848afc6";
    static final String HOSTS_MAP_MD5 = "c03151517a915d0da6218870e99631e6";

    @Test
    void hostGatesRows_isTheFrozenCopy() {
        assertThat(GateData.md5("host-gates.rows")).isEqualTo(HOST_GATES_ROWS_MD5);
    }

    @Test
    void entryPointsRows_isTheFrozenCopy() {
        assertThat(GateData.md5("entry-points.rows")).isEqualTo(ENTRY_POINTS_ROWS_MD5);
    }

    @Test
    void hostStepsRows_isTheFrozenCopy() {
        assertThat(GateData.md5("host-steps.rows")).isEqualTo(HOST_STEPS_ROWS_MD5);
    }

    @Test
    void hostsMap_isTheGenerationOfEntryPointsRows() {
        assertThat(GateData.read("hosts.map")).isEqualTo(RowsLint.hostsMap(GateData.read("entry-points.rows")));
        assertThat(GateData.md5("hosts.map")).isEqualTo(HOSTS_MAP_MD5);
    }

    @Test
    void hostsMap_namesEveryHostOnce_withBothEras() {
        assertThat(GateData.read("hosts.map").lines().toList()).containsExactly("bigboy bigboy-aether aether bigboy-temper temper",
                                                                                "cloudbb-9 cloudbb-9 aether cloudbb-9-temper temper",
                                                                                "cloudbb-10 cloudbb-10 aether cloudbb-10-temper temper");
    }

    @Test
    void placeholders_areKept_notSubstituted() {
        assertThat(GateData.read("host-gates.rows")).contains("<T>", "<A>", "<D>");
        assertThat(GateData.read("entry-points.rows")).contains("<T>", "<A>", "<D>");
    }
}

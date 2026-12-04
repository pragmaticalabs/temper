package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// S0 G3 under the big-bang plan (bigbang-plan.md §2 "G3 rows and lint", C-BB-PLAN §5.3): the gate's data files are the frozen design's
/// rows (design-v2-r13j, `rows/`; byte copies in `frozen-r13j/`) minus the ten dropped row ids, derived by `derive.py`, never hand-edited.
/// `<T>`, `<A>`, `<D>` stay for the installer (G5) to substitute.
///
/// Two layers: the frozen copies are pinned (a change is a design change and moves the pin with the frozen round it came from), and
/// the derived files are pinned AND reproduced: [#derivation_reproducesTheFiles] runs the script, and
/// [#theDerivedRows_areTheFrozenRowsMinusTheTenIds] re-derives them a second, independent way (here, in Java) so a script that drops
/// the wrong thing cannot agree with itself. `hosts.map` is `<block> <v2alias> <v2uid>`, generated from `entry-points.rows`' `map:` lines
/// (§13.4.7); its pin is the md5 of that generation and [#hostsMap_isTheGenerationOfEntryPointsRows] holds the file to the generator.
class RowsPinTest {
    static final String FROZEN_HOST_GATES_MD5 = "142fda069f02862a712236c73429c522";
    static final String FROZEN_ENTRY_POINTS_MD5 = "e4ee9c38adbbb7567fabc250874aa1ed";
    static final String FROZEN_HOST_STEPS_MD5 = "51a0d2046621c6c7f50942260848afc6";

    static final String HOST_GATES_ROWS_MD5 = "86fd3ad9c8255da16d748a9aca9d2040";
    static final String ENTRY_POINTS_ROWS_MD5 = "e4ee9c38adbbb7567fabc250874aa1ed";
    static final String HOST_STEPS_ROWS_MD5 = "505cc0ab52b1e33bce66929ff9e9ed2f";
    static final String HOSTS_MAP_MD5 = "f466e04df7eac5869504036ce722336d";

    static final String PROSE_CLAUSE = ", and `unseed` leaves them";

    @Test
    void frozenCopies_areTheFrozenRows() {
        assertThat(GateData.md5("frozen-r13j/host-gates.rows")).isEqualTo(FROZEN_HOST_GATES_MD5);
        assertThat(GateData.md5("frozen-r13j/entry-points.rows")).isEqualTo(FROZEN_ENTRY_POINTS_MD5);
        assertThat(GateData.md5("frozen-r13j/host-steps.rows")).isEqualTo(FROZEN_HOST_STEPS_MD5);
    }

    @Test
    void hostGatesRows_isTheFrozenRowsMinusTheTenIds() {
        assertThat(GateData.md5("host-gates.rows")).isEqualTo(HOST_GATES_ROWS_MD5);
    }

    @Test
    void entryPointsRows_isTheFrozenCopy() {
        assertThat(GateData.md5("entry-points.rows")).isEqualTo(ENTRY_POINTS_ROWS_MD5);
    }

    @Test
    void hostStepsRows_isTheFrozenStepsMinusTheTenIds() {
        assertThat(GateData.md5("host-steps.rows")).isEqualTo(HOST_STEPS_ROWS_MD5);
    }

    @Test
    void hostsMap_isTheGenerationOfEntryPointsRows() {
        assertThat(GateData.read("hosts.map")).isEqualTo(RowsLint.hostsMap(GateData.read("entry-points.rows")));
        assertThat(GateData.md5("hosts.map")).isEqualTo(HOSTS_MAP_MD5);
    }

    @Test
    void hostsMap_namesEveryHostOnce_withTheV2LoginOnly() {
        assertThat(GateData.read("hosts.map").lines().toList()).containsExactly("bigboy bigboy-temper temper",
                                                                                "cloudbb-9 cloudbb-9-temper temper",
                                                                                "cloudbb-10 cloudbb-10-temper temper");
    }

    @Test
    void placeholders_areKept_notSubstituted() {
        assertThat(GateData.read("host-gates.rows")).contains("<T>", "<A>", "<D>");
        assertThat(GateData.read("entry-points.rows")).contains("<T>", "<A>", "<D>");
    }

    // ---- the derivation ----
    @Test
    void derivation_reproducesTheFiles(@org.junit.jupiter.api.io.TempDir Path out) throws Exception {
        var run = new ProcessBuilder("python3", "-I", GateData.ROWS_DIR.resolve("derive.py").toString(), GateData.ROWS_DIR.resolve("frozen-r13j").toString(), out.toString())
                .redirectErrorStream(true)
                .start();
        var log = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(run.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(run.exitValue()).as(log).isZero();

        for (var name : new String[]{"host-gates.rows", "entry-points.rows", "host-steps.rows", "hosts.map"}) {
            assertThat(Files.readAllBytes(out.resolve(name))).as(name).isEqualTo(Files.readAllBytes(GateData.ROWS_DIR.resolve(name)));
        }
    }

    @Test
    void theDerivationsDroppedIds_areTheLintsList() throws IOException, InterruptedException {
        var run = new ProcessBuilder("python3", "-I", GateData.ROWS_DIR.resolve("derive.py").toString(), "--ids").start();
        var ids = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().toList();

        assertThat(run.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(ids).containsExactlyInAnyOrderElementsOf(RowsLint.DROPPED_IDS);
    }

    @Test
    void theDerivedRows_areTheFrozenRowsMinusTheTenIds() {
        var frozenGates = GateData.read("frozen-r13j/host-gates.rows");
        var frozenSteps = GateData.read("frozen-r13j/host-steps.rows");
        var gates = Arrays.stream(frozenGates.split("\n\n", -1))
                          .filter(chunk -> RowsLint.DROPPED_IDS.stream().noneMatch(id -> idOf(chunk).equals("id: " + id)))
                          .collect(Collectors.joining("\n\n"));
        var steps = frozenSteps.lines()
                               .filter(l -> !(l.startsWith("step: ") && RowsLint.DROPPED_IDS.contains(l.substring(l.lastIndexOf(" | ") + 3))))
                               .collect(Collectors.joining("\n", "", "\n"));

        assertThat(frozenGates).contains(PROSE_CLAUSE);
        assertThat(GateData.read("host-gates.rows")).isEqualTo(gates.replace(PROSE_CLAUSE, ""));
        assertThat(GateData.read("host-steps.rows")).isEqualTo(steps);
        assertThat(GateData.read("entry-points.rows")).isEqualTo(GateData.read("frozen-r13j/entry-points.rows"));
    }

    private static String idOf(String chunk) {
        return chunk.lines().filter(l -> !l.isEmpty() && !l.startsWith("#")).findFirst().orElse("");
    }
}

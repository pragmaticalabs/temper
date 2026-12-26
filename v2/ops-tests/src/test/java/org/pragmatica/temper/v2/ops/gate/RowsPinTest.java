package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// S0 G3 under the big-bang plan (bigbang-plan.md §2 "G3 rows and lint", C-BB-PLAN §5.3): the gate's data files are the frozen design's
/// rows (design-v2-r13j, `rows/`; byte copies in `frozen-r13j/`) minus the ten dropped row ids, derived by `derive.py`, never hand-edited.
/// `<T>`, `<A>`, `<D>` stay for the installer (G5) to substitute.
///
/// Two layers: the frozen copies are pinned (a change is a design change and moves the pin with the frozen round it came from), and
/// the derived files are pinned AND reproduced: [#derivation_reproducesTheFiles] runs the script, and
/// [#theDerivedRows_areTheFrozenRowsMinusTheTenIds] re-derives them a second, independent way (here, in Java) so a script that drops
/// the wrong thing cannot agree with itself. `entry-points.rows` is the frozen copy without its `first-act:` lines, its `map:` lines and
/// `from <stage>` (C-V2-TIERS §13.4 E4; C-V224-GUESSES); `host-steps.rows` and `hosts.map` are dropped (E3, E4) and [RowsDroppedTest] pins that they are gone.
class RowsPinTest {
    static final String FROZEN_HOST_GATES_MD5 = "142fda069f02862a712236c73429c522";
    static final String FROZEN_ENTRY_POINTS_MD5 = "e4ee9c38adbbb7567fabc250874aa1ed";
    static final String FROZEN_HOST_STEPS_MD5 = "51a0d2046621c6c7f50942260848afc6";

    static final String HOST_GATES_ROWS_MD5 = "f177101a30d71415c5e8d97e6253bcb6";
    static final String ENTRY_POINTS_ROWS_MD5 = "964f98a465b7f7c76b7f40352af6c842";  // C-STK-R1 3: the temperd row says User=temperd

    static final String PROSE_CLAUSE = ", and `unseed` leaves them";
    /// C-V2-LAYOUT-A: the three surviving script paths move under the one v2 prefix (derive.py PATH); the frozen copies keep the old one.
    static final String SUPERSEDED_DIR = "/usr/local/lib/temper-gate/";
    static final String V2_GATE_LIB = "/usr/local/lib/temper-v2/gate/lib/";
    /// C-V2-LAYOUT-B (CTO, C7): the two C7 acts run the narrow root program `provision/oomd-dropins` with the verb pinned, not `seed-host c7-on|c7-off`.
    /// C-STK-R1 3 (C-INSTALL-PLAN G4): the temperd row's three lines, frozen -> live, inside the `id: temperd` block only (derive.py TEMPERD_LINES)
    static final java.util.Map<String, String> TEMPERD_LINES = java.util.Map.of(
            "what: `temperd.service`, a system unit with `User=temper`, `NoNewPrivileges=yes`",
            "what: `temperd.service`, a system unit with `User=temperd` (its own static system user, C-INSTALL-PLAN G4), `NoNewPrivileges=yes`",
            "fence: `NoNewPrivileges=yes`: sudo's setuid bit does not apply, so no `sudo temper-gate` from it",
            "fence: uid `temperd`, not `temper`: a job (uid `temper`) cannot read its environ or its 0600 key (G4); `NoNewPrivileges=yes`: sudo's setuid bit does not apply, so no `sudo temper-gate` from it",
            "enforcer: the kernel (no_new_privs); systemd",
            "enforcer: the kernel (DAC on uid `temperd`; no_new_privs); systemd");
    static final String C7_ON = "act: gate /usr/local/sbin/seed-host c7-on | target: the drop-ins and `systemd-oomd` (fixed by `seed-host`)";
    static final String C7_ON_V2 = "act: gate /usr/local/lib/temper-v2/provision/oomd-dropins on | target: the drop-ins and `systemd-oomd` (fixed by `oomd-dropins`)";
    static final String C7_OFF = "act: gate /usr/local/sbin/seed-host c7-off | target: the same";
    static final String C7_OFF_V2 = "act: gate /usr/local/lib/temper-v2/provision/oomd-dropins off | target: the same";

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
    void entryPointsRows_isTheFrozenCopyWithoutFirstActsMapLinesAndFromStage() {
        assertThat(GateData.md5("entry-points.rows")).isEqualTo(ENTRY_POINTS_ROWS_MD5);
    }

    @Test
    void theFrozenCopies_keepTheSupersededPath_andTheLiveRowsHoldTheNewOneThreeTimes() {
        assertThat(GateData.read("frozen-r13j/host-gates.rows")).contains(SUPERSEDED_DIR);
        assertThat(GateData.read("host-gates.rows")).doesNotContain(SUPERSEDED_DIR);
        assertThat(GateData.read("host-gates.rows").split(java.util.regex.Pattern.quote(V2_GATE_LIB), -1)).hasSize(4);
    }

    @Test
    void placeholders_areKept_notSubstituted() {
        assertThat(GateData.read("host-gates.rows")).contains("<T>", "<A>", "<D>");
        assertThat(GateData.read("entry-points.rows")).contains("<T>");
    }

    // ---- the derivation ----
    @Test
    void derivation_reproducesTheFiles(@org.junit.jupiter.api.io.TempDir Path out) throws Exception {
        var run = HermeticProcess.start(HermeticProcess.builder("python3", "-I", GateData.ROWS_DIR.resolve("derive.py").toString(), GateData.ROWS_DIR.resolve("frozen-r13j").toString(), out.toString())
                .redirectErrorStream(true));
        var log = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(run.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(run.exitValue()).as(log).isZero();

        for (var name : new String[]{"host-gates.rows", "entry-points.rows"}) {
            assertThat(Files.readAllBytes(out.resolve(name))).as(name).isEqualTo(Files.readAllBytes(GateData.ROWS_DIR.resolve(name)));
        }
    }

    @Test
    void theDerivationsDroppedIds_areTheLintsList() throws IOException, InterruptedException {
        var run = HermeticProcess.start(HermeticProcess.builder("python3", "-I", GateData.ROWS_DIR.resolve("derive.py").toString(), "--ids"));
        var ids = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().toList();

        assertThat(run.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(ids).containsExactlyInAnyOrderElementsOf(Stream.concat(RowsLint.DROPPED_IDS.stream(), RowsLint.DROPPED_ROW_IDS.stream()).toList());
    }

    @Test
    void theDerivedRows_areTheFrozenRowsMinusTheTenIds() {
        var frozenGates = GateData.read("frozen-r13j/host-gates.rows");
        var frozenEntry = GateData.read("frozen-r13j/entry-points.rows");
        var gates = Arrays.stream(frozenGates.split("\n\n", -1))
                          .filter(chunk -> Stream.concat(RowsLint.DROPPED_IDS.stream(), RowsLint.DROPPED_ROW_IDS.stream()).noneMatch(id -> idOf(chunk).equals("id: " + id)))
                          .collect(Collectors.joining("\n\n"));
        var entryLines = frozenEntry.lines()
                                    .filter(l -> !l.isBlank() && !l.startsWith("#") && !l.startsWith("first-act: ") && !l.startsWith("map: "))
                                    .map(l -> l.startsWith("hosts: ")
                                              ? l.replaceAll(" from S[0-9A-Z]+", "")
                                              : l)
                                    .collect(Collectors.toCollection(java.util.ArrayList::new));
        var temperd = entryLines.indexOf("id: temperd");
        var replaced = 0;

        for (var n = temperd + 1; n < entryLines.size() && !entryLines.get(n).startsWith("id: "); n++) {
            var live = TEMPERD_LINES.get(entryLines.get(n));

            if (live != null) {
                entryLines.set(n, live);
                replaced++;
            }
        }
        assertThat(replaced).as("the temperd row's three frozen lines").isEqualTo(3);
        assertThat(frozenGates).as("the prose clause names `unseed` inside the seed-host row, which is dropped whole").contains(PROSE_CLAUSE);
        assertThat(GateData.read("host-gates.rows")).isEqualTo(gates.replace(C7_ON, C7_ON_V2).replace(C7_OFF, C7_OFF_V2).replace(SUPERSEDED_DIR, V2_GATE_LIB));
        assertThat(frozenEntry.lines().filter(l -> l.startsWith("first-act: ")).count()).isEqualTo(3);
        assertThat(frozenEntry.lines().filter(l -> l.startsWith("map: ")).count()).isEqualTo(3);
        assertThat(GateData.read("entry-points.rows").lines().filter(l -> !l.isBlank() && !l.startsWith("#")).toList()).isEqualTo(entryLines);
    }

    private static String idOf(String chunk) {
        return chunk.lines().filter(l -> !l.isEmpty() && !l.startsWith("#")).findFirst().orElse("");
    }
}

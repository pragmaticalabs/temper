package org.pragmatica.temper.dist;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// The identity close and its reopen (design §13.2.2; frozen/design-v2-r13j/stages/S0A.md `IdentityCloseInverseTest`), on a probe user in a box: the state line
/// (the passwd entry, the shadow fields, `passwd -S`, both key files' md5, the linger file, the crontab's md5, the marker), with the
/// probe seeded so that every act changes state, before the close equals the line after the reopen, for a full close and for a kill
/// after each act 1-8. The close script is the design's row as-is (`src/test/resources/v1close/`, md5 pinned below; never edited): its
/// `arms` self-test runs once in the box and each test reads the lines of the arm it pins. The mutations are the arms' own (A10: drop
/// the expire, linger, crontab or keys inverse: red; A10e: a corrupt saved crontab is not installed) and `bb-mutate`'s on the copy.
class IdentityCloseInverseTest {
    private static final Path RES = Path.of("src/test/resources/v1close");
    private static final Map<String, String> ROW_MD5 = Map.of("v1-identity-close.sh", "a5c6b9b67191dace8d31f93499974bcd",
                                                              "close-precondition.py", "6a77b37940edd30728c8134bae2747e0",
                                                              "v1-route-probe.sh", "4d489bb70fa72064093a7ad40048744a");

    private static String unmet;
    private static BbFixtures.Outcome arms;
    private static List<String> lines;

    @BeforeAll
    static void runTheArmsOnce() throws Exception {
        unmet = V1Box.unmet();

        if (unmet != null) {
            return;
        }

        try (var box = V1Box.start()) {
            box.sh("mkdir -p /opt/v1c && chmod 755 /opt/v1c");

            for (var f : ROW_MD5.keySet()) {
                box.put(RES.resolve(f), "/opt/v1c/" + f, f.endsWith(".py") ? "644" : "755");
            }

            box.put(BbFixtures.OPS_BB.resolve("identity-read.sh"), "/opt/v1c/identity-read.sh", "755");
            box.put(BbFixtures.OPS_BB.resolve("identity-check.py"), "/opt/v1c/identity-check.py", "644");
            arms = box.sh(1500, null, "bash /opt/v1c/v1-identity-close.sh arms");
            lines = arms.stdout().lines().toList();
        }
    }

    @AfterAll
    static void forgetTheRun() {
        arms = null;
    }

    @BeforeEach
    void theBoxRan() {
        if (BbFixtures.buildHost()) {
            assertThat(unmet).as("a bb build host must run the identity box (no skip on a build host)").isNull();
        }

        assumeTrue(unmet == null, unmet);
    }

    private String line(String id) {
        return lines.stream().filter(l -> l.startsWith("ok   " + id + ":") || l.startsWith("BAD  " + id + ":")).findFirst()
                    .orElseThrow(() -> new AssertionError("no arm line " + id + " in: " + String.join(" | ", lines.stream().limit(60).toList())));
    }

    private void ok(String id) {
        assertThat(line(id)).startsWith("ok   " + id + ":");
    }

    @Test
    void theCloseScriptAndItsHelpersAreTheDesignRows() throws Exception {
        for (var e : ROW_MD5.entrySet()) {
            assertThat(BbFixtures.md5(RES.resolve(e.getKey()))).as(e.getKey()).isEqualTo(e.getValue());
        }
    }

    @Test
    void theControlsRead_theProbeCanSuBeforeTheClose_andThePreconditionIsGreen() {
        ok("A00-precondition-green");
        ok("A0-open-control-su");
    }

    @Test
    void aFullCloseThenTheReopenRestoresTheStateLineExactly() {
        ok("A7-reopen-inverse");
        ok("A8-open-after-reopen");
    }

    @Test
    void theCloseReallyClosed_soTheRoundTripIsNotVacuous() {
        for (var id : List.of("A1-su-refused", "A2-expiry-alone-refused", "A4-keys-aside", "A5-shell", "A5b-linger-off", "A5c-crontab-off")) {
            ok(id);
        }

        assertThat(line("A6-marker-last")).startsWith("ok").contains("(8 acts)");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    void aKillAfterActNChangesTheState_andTheReopenFromTheJournalRestoresIt(int act) {
        ok("A9-killed-at-" + act + "-changed");
        ok("A9-kill-after-act-" + act);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expire", "linger", "crontab", "keys"})
    void aReopenWithoutOneInverseIsRed_theInstrumentCanFail(String kind) {
        ok("A10-mutant-skip-" + kind + "-is-red");
    }

    @Test
    void aCorruptSavedCrontabIsNotInstalled() {
        ok("A10e-corrupt-save-refused");
    }

    @Test
    void theWholeSelfTestEndsWithNoBadArm() {
        assertThat(arms.rc()).as(arms.stderr()).isZero();
        assertThat(lines).noneMatch(l -> l.startsWith("BAD"));
        assertThat(lines).contains("arms: bad=0");
    }
}

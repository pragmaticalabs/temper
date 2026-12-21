package org.pragmatica.temper.v2.ops.provision;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/// #501 F1 (the #488 level raise): temper-provision checks the TARGET terms, the commit's blob for the host, with the commit's own temper-terms against
/// the host's live MemTotal in preflight, so before any write, DRY and LIVE alike. Failure input: #488's cloudbb-14 apply, where seed-host's check read
/// the terms only after etc-temper had installed them, so a refused file was already on the host. Each refusal leaves the root byte for byte unchanged.
class ProvisionTargetTermsCheckTest {
    /// cloudbb-16's committed terms (a lawful cloud host, Q about 26.9 GiB) as the fixture host's blob
    private static final Path C16 = Path.of("..", "..", "ops", "v2", "provision", "terms", "cloudbb-16.toml").toAbsolutePath().normalize();
    private static final long C16_MEMTOTAL = 32_749_125_632L;
    /// v501a's m3: memtotal 2 GiB, below the file's own budgets (Q negative)
    private static final long M3_MEMTOTAL = 2_147_483_648L;
    /// a target commit's temper-terms from before #501: it loads, and has no check_candidate
    private static final String OLD_TIP_PROGRAM = "#!/usr/bin/python3 -I\n# temper-terms, before #501\nclass Refusal(Exception):\n    pass\n";

    @TempDir
    Path work;

    private static String c16(long memtotal) throws Exception {
        return Files.readString(C16).replace("host = \"cloudbb-16\"", "host = \"" + ProvisionFixture.HOST + "\"")
                    .replace("memtotal = " + C16_MEMTOTAL, "memtotal = " + memtotal);
    }

    @Test
    void aLawfulTarget_passesTheCheck_andPlanningGoesOn() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealTermsCheck(c16(C16_MEMTOTAL));
        f.writeMeminfo(C16_MEMTOTAL);

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.out()).as("<<target-terms lawful: no terms-check refusal>>").doesNotContain("terms-check");
        assertThat(r.out()).as("<<target-terms lawful: the plan is read past preflight>>").contains("plan terms-tree");
    }

    @Test
    void aTargetBelowItsOwnBudgets_isRefusedLive_beforeAnyWrite() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealTermsCheck(c16(M3_MEMTOTAL));
        f.writeMeminfo(M3_MEMTOTAL);

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<target-terms m3 live rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<target-terms m3 names the refusal>>").contains("terms-check: temper-terms refused terms-q-small");
        assertThat(f.snapshot()).as("<<target-terms m3: root unchanged, no /etc/temper/terms written>>").isEqualTo(before);
        assertThat(Files.exists(f.root.resolve("etc/temper/terms"))).as("<<target-terms m3: no terms file>>").isFalse();
    }

    @Test
    void aTargetBelowItsOwnBudgets_isRefusedInDry() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealTermsCheck(c16(M3_MEMTOTAL));
        f.writeMeminfo(M3_MEMTOTAL);

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<target-terms m3 dry rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<target-terms m3 dry names the refusal>>").contains("terms-check: temper-terms refused terms-q-small");
    }

    @Test
    void aTargetAboveTheLiveMemtotal_isRefusedMemtotalDrop() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitRealTermsCheck(c16(C16_MEMTOTAL));
        f.writeMeminfo(C16_MEMTOTAL - (1L << 30));

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<target-terms drop live rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<target-terms drop names the refusal>>").contains("terms-check: temper-terms refused memtotal-drop");
        assertThat(f.snapshot()).as("<<target-terms drop: root unchanged>>").isEqualTo(before);
    }

    /// CTO 12-21: an old tip (its temper-terms predates check_candidate) stays provisionable, checked by the host's installed temper-terms (LIB/terms).
    @Test
    void anOldTipWithLawfulTerms_isCheckedByTheCurrentChecker_andPlanningGoesOn() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitTermsProgram(OLD_TIP_PROGRAM, c16(C16_MEMTOTAL));
        f.writeMeminfo(C16_MEMTOTAL);
        f.installCurrentChecker();

        var r = f.dry(ProvisionFixture.SCRIPT);

        assertThat(r.out()).as("<<old tip lawful: no terms-check refusal>>").doesNotContain("terms-check");
        assertThat(r.out()).as("<<old tip lawful: the plan is read past preflight>>").contains("plan terms-tree");
    }

    @Test
    void anOldTipWithM3Terms_isStillRefusedByTheCurrentChecker() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitTermsProgram(OLD_TIP_PROGRAM, c16(M3_MEMTOTAL));
        f.writeMeminfo(M3_MEMTOTAL);
        f.installCurrentChecker();

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<old tip m3 live rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<old tip m3 names the refusal and the checker>>").contains("terms-check: temper-terms refused terms-q-small")
                           .containsPattern("checker \\S*temper-terms\\)");
        assertThat(f.snapshot()).as("<<old tip m3: root unchanged>>").isEqualTo(before);
    }

    /// With no checker that has check_candidate (neither the commit's nor the host's installed one), the terms cannot be checked: refused, never written unchecked.
    @Test
    void anOldTipWithNoCurrentChecker_isRefused_neverAnUncheckedWrite() throws Exception {
        var f = ProvisionScenarios.fresh(work);

        f.commitTermsProgram(OLD_TIP_PROGRAM, ProvisionFixture.TERMS);

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<no checker live rc>> %s", r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<no checker names it>>").contains("predates check_candidate");
        assertThat(f.snapshot()).as("<<no checker: root unchanged>>").isEqualTo(before);
    }
}

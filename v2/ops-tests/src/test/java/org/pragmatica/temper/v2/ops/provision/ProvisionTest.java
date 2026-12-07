package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// `temper-provision` against a fake root (DESTDIR style: `--root` and `--tools`): order, idempotence, refusals, resumption.
/// The scenarios are `ProvisionScenarios` methods so `ProvisionMutantTest` can run the same assertions against mutants.
class ProvisionTest {
    @TempDir
    Path work;

    @Test
    void freshLiveRunActsInTheDeclaredOrder() throws Exception {
        ProvisionScenarios.freshLive(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void resultCarriesNoV1IdentityAndTheExactSubstitutionsAndLedger() throws Exception {
        ProvisionScenarios.result(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void secondRunSkipsEveryStepAndChangesNothing() throws Exception {
        ProvisionScenarios.secondRunSkips(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void dryRunWritesNothing() throws Exception {
        ProvisionScenarios.dryWritesNothing(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aHostWithTheV1LoginIsRefusedBeforeAnyWrite() throws Exception {
        ProvisionScenarios.aetherRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aUidTemperThatIsNotOursIsRefused() throws Exception {
        ProvisionScenarios.foreignTemperRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aForeignFileMetByALaterStepRefusesBeforeAnyEarlierStepWrites() throws Exception {
        ProvisionScenarios.foreignFileRefusedBeforeAnyWrite(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anAbsentSeedHostIsRefusedAndNeverStubbed() throws Exception {
        ProvisionScenarios.seedHostAbsentRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aToolWithoutARealFlagIsRefusedInThePreflight() throws Exception {
        ProvisionScenarios.flagAbsentRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void visudoChecksTheAsideLineBeforeItIsInstalled() throws Exception {
        ProvisionScenarios.visudoGuardsTheLine(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aFailedRunResumesAtTheFailedStep() throws Exception {
        ProvisionScenarios.resumes(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aLiveTipThatIsNotTheSourceHeadIsRefused() throws Exception {
        ProvisionScenarios.wrongTipRefused(ProvisionFixture.SCRIPT, work);
    }

    /// C-S0-CODE (3), verbatim: `grep -nE 'MemTotal|meminfo'` over the whole file finds nothing. Docstring and comments are in the file.
    @Test
    void theProvisionerNeverComputesFromMemTotal() throws Exception {
        assertThat(memLines(Files.readString(ProvisionFixture.SCRIPT))).as("<<C-S0-CODE (3) grep over the whole file>>").isEmpty();
    }

    static java.util.List<String> memLines(String text) {
        var found = new java.util.ArrayList<String>();
        var n = 0;

        for (var line : text.split("\n", -1)) {
            n++;

            if (java.util.regex.Pattern.compile("MemTotal|meminfo").matcher(line).find()) {
                found.add(n + ": " + line.strip());
            }
        }

        return found;
    }

    @Test
    void theMemTotalScanSeesADocstringAComment() {
        assertThat(memLines("\"\"\"never from MemTotal\"\"\"\nx = 1\n")).hasSize(1);
        assertThat(memLines("# reads /proc/meminfo\n")).hasSize(1);
        assertThat(memLines("q0 = args.q0\n")).isEmpty();
    }

    @Test
    void q0IsAnArgumentAndItsAbsenceIsAUsageError() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.raw(ProvisionFixture.SCRIPT, "--src", f.src.toString(), "--digest", ProvisionFixture.DIGEST, "--login-key", ProvisionFixture.KEY_ARG);

        assertThat(r.rc()).as(r.out()).isEqualTo(2);
    }
}

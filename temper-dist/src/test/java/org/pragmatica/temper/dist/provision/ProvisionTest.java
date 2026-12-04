package org.pragmatica.temper.dist.provision;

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

    @Test
    void theProvisionerNeverComputesFromMemTotal() throws Exception {
        var code = Files.readString(ProvisionFixture.SCRIPT).lines().filter(l -> !l.stripLeading().startsWith("#")).reduce("", (a, b) -> a + b + "\n");
        var body = code.substring(code.indexOf("import argparse"));

        assertThat(body).doesNotContain("meminfo").doesNotContain("sysconf").doesNotContain("MemTotal");
    }

    @Test
    void q0IsAnArgumentAndItsAbsenceIsAUsageError() throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.raw(ProvisionFixture.SCRIPT, "--src", f.src.toString(), "--digest", ProvisionFixture.DIGEST, "--login-key", f.key.toString());

        assertThat(r.rc()).as(r.out()).isEqualTo(2);
    }
}

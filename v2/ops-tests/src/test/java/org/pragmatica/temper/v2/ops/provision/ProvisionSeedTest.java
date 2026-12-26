package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;


/// The provisioner's seed-host call and what makes it run again. The scenarios are in `ProvisionSeedScenarios`.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionSeedTest {
    @TempDir
    Path work;

    @Test
    void seedHostGetsTheFixedArgvAndNoEnvironmentRoot() throws Exception {
        ProvisionSeedScenarios.seedHostGetsTheFixedArgv(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void throughAndMoveArePassedToSeedHostAsGiven() throws Exception {
        ProvisionSeedScenarios.throughAndMoveArePassedAsGiven(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theTerraTarIsNamedByTheCommitsPinAndSeedHostIsGivenIt() throws Exception {
        ProvisionSeedScenarios.theTerraTarIsNamedByTheCommitsPinNotTheHosts(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aCommitWithoutAPinIsRefusedBeforeAnyWrite() throws Exception {
        ProvisionSeedScenarios.aCommitWithoutAPinIsRefusedBeforeAnyWrite(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aThroughThatIsNotAStageNameIsAUsageError() throws Exception {
        ProvisionSeedScenarios.aThroughThatIsNotAStageNameIsAUsageError(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void seedHostRunsAgainWhenTheLastSeedHostLineCarriesAnotherHash() throws Exception {
        ProvisionSeedScenarios.seedHostRunsAgainWhenTheLastLinesHashDiffers(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void onlyTheLastSeedHostLineDecidesTheSkip() throws Exception {
        ProvisionSeedScenarios.onlyTheLastSeedHostLineCounts(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anUnseedAfterTheLastSeedHostLineRunsApplyAgain() throws Exception {
        ProvisionSeedScenarios.anUnseedAfterTheLastSeedHostLineRunsApplyAgain(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theProvisionerNeverWritesTheUserSlice() throws Exception {
        ProvisionSeedScenarios.theProvisionerNeverWritesTheUserSlice(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aBareRerunAfterThroughRunsApplyAgain() throws Exception {
        ProvisionSeedScenarios.aBareRerunAfterThroughRunsApplyAgain(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aMoveAfterAPlainRunRunsApplyAgain() throws Exception {
        ProvisionSeedScenarios.aMoveAfterAPlainRunRunsApplyAgain(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aChangedSeedHostRunsApplyAgainOnUnchangedTerms() throws Exception {
        ProvisionSeedScenarios.aChangedSeedHostRunsApplyAgainOnUnchangedTerms(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aChangedDockerRootRunsApplyAgainAndOnlyOnce() throws Exception {
        ProvisionSeedScenarios.aChangedDockerRootRunsApplyAgainOnce(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void termsThatChangeQRunApplyAgainAndOnlyOnce() throws Exception {
        ProvisionSeedScenarios.changedTermsRunApplyAgainOnce(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aHostProvisionedBeforePassesAndItsLeftoversStay() throws Exception {
        ProvisionSeedScenarios.anOldShapeHostPassesAndItsLeftoversStay(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theSameStageSetAgainIsSkipped() throws Exception {
        ProvisionSeedScenarios.theSameStageSetAgainIsSkipped(ProvisionFixture.SCRIPT, work);
    }
}

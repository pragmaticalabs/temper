package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;


/// The provisioner's seed-host call and its S3 check (C-SH-PLAN 2-6, 13, 15, 17). The scenarios are in `ProvisionSeedScenarios`.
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
    void aThroughThatIsNotAStageNameIsAUsageError() throws Exception {
        ProvisionSeedScenarios.aThroughThatIsNotAStageNameIsAUsageError(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void seedHostRunsAgainWhenTheLastSeedHostLineCarriesOtherTerms() throws Exception {
        ProvisionSeedScenarios.seedHostRunsAgainWhenTheLastLinesTermsDiffer(ProvisionFixture.SCRIPT, work);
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
    void anAetherThatHoldsNoPrivilegeOverTemperProceeds() throws Exception {
        ProvisionSeedScenarios.anAetherThatHoldsNothingProceeds(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anotherIdentityHoldingPrivilegeOverTemperIsRefusedBeforeAnyWrite() throws Exception {
        ProvisionSeedScenarios.anotherIdentityWithPrivilegeIsRefusedBeforeAnyWrite(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aGroupTemperWithNoOtherMemberPasses() throws Exception {
        ProvisionSeedScenarios.aGroupTemperWithNoOtherMemberPasses(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anUnreadS3SourceIsRefused() throws Exception {
        ProvisionSeedScenarios.anUnreadReaderIsRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theS3ReaderIsLoadedFromTheTipCommitNotTheWorkingTree() throws Exception {
        ProvisionSeedScenarios.theReaderIsLoadedFromTheTipCommit(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aDryRunIsRefusedByS3Too() throws Exception {
        ProvisionSeedScenarios.aDryRunIsRefusedByS3Too(ProvisionFixture.SCRIPT, work);
    }
}

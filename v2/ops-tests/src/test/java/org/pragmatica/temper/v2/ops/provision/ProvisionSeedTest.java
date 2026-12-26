package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;


/// The provisioner's seed-host call and its S3 check (C-SH-PLAN 2-6, 13, 15, 17). The scenarios are in `ProvisionSeedScenarios`.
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
    void aLongMultiRowS3FindingIsShownWhole() throws Exception {
        ProvisionSeedScenarios.aLongMultiRowFindingIsShownWhole(ProvisionFixture.SCRIPT, work);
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

    @Test
    void realReaderGreenArm() throws Exception {
        ProvisionSeedScenarios.theRealReaderPassesAHostWithNoOtherIdentity(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void realReaderRedArmASecondSudoer() throws Exception {
        ProvisionSeedScenarios.theRealReaderRefusesASecondSudoerThatIsNotListed(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theInvokingOwnerIsSeededAsTheAdmin() throws Exception {
        ProvisionSeedScenarios.theInvokingOwnerIsTheAdmin(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aFurtherAdminComesOnlyFromTheFlag() throws Exception {
        ProvisionSeedScenarios.aFurtherAdminComesOnlyFromTheFlag(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aPolkitExceptionFromTheFlagIsJudgedAndWritten() throws Exception {
        ProvisionSeedScenarios.aPolkitExceptionFromTheFlagIsJudgedAndWritten(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aPolkitExceptionWhoseFileDoesNotHashToTheRowIsRefused() throws Exception {
        ProvisionSeedScenarios.aPolkitExceptionWhoseFileDoesNotHashToTheRowIsRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aPolkitExceptionThatIsNotAccountPathSha256IsAUsageError() throws Exception {
        ProvisionSeedScenarios.aPolkitExceptionThatIsNotAccountPathSha256IsAUsageError(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aGroupExceptionFromTheFlagIsJudgedAndWritten() throws Exception {
        ProvisionSeedScenarios.aGroupExceptionFromTheFlagIsJudgedAndWritten(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anAttestedPolkitExceptionCoversAnUnreadFileAndIsPrintedApart() throws Exception {
        ProvisionSeedScenarios.anAttestedPolkitExceptionCoversAnUnreadFileAndIsPrintedApart(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aPolkitExceptionFileThatHoldsRowsIsKept() throws Exception {
        ProvisionSeedScenarios.aPolkitExceptionFileThatHoldsRowsIsKept(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aWorldWritableEtcTemperIsRefusedAndNothingIsWritten() throws Exception {
        ProvisionSeedScenarios.aWorldWritableEtcTemperIsRefusedByTheRealReader(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anAdminsListThatNamesTheOwnerIsKept() throws Exception {
        ProvisionSeedScenarios.anAdminsListThatNamesTheOwnerIsKept(ProvisionFixture.SCRIPT, work);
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
    void theSameStageSetAgainIsSkipped() throws Exception {
        ProvisionSeedScenarios.theSameStageSetAgainIsSkipped(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anAdminsListThatIsItselfWritableIsNeverGreen() throws Exception {
        ProvisionSeedScenarios.anAdminsListThatIsItselfWritableIsNeverGreen(ProvisionFixture.SCRIPT, work);
    }
}

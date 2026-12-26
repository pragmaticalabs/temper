package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;


/// C-B5-LEDGER-VALUES-R: the scenarios live in [ProvisionTermsScenarios] so the mutant test runs the same assertions against mutants. One behaviour per test.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class ProvisionTermsTest {
    @TempDir
    Path work;

    @Test
    void anAbsentHostIsAUsageError() throws Exception {
        ProvisionTermsScenarios.anAbsentHostIsAUsageError(ProvisionFixture.SCRIPT, work);
    }

    @ParameterizedTest(name = "--host {0}")
    @ValueSource(strings = {"-x", ".hidden", "a/b", "a b", "../x", "x\ny"})
    void aHostThatIsNotAnIdTokenIsAUsageErrorAndNothingIsWritten(String host) throws Exception {
        ProvisionTermsScenarios.aHostThatIsNotAnIdTokenIsAUsageErrorAndNothingIsWritten(ProvisionFixture.SCRIPT, work, host);
    }

    @Test
    void aHostWithNoTermsFileAtTheTipIsRefusedNamedAndNothingIsWritten() throws Exception {
        ProvisionTermsScenarios.aHostWithNoTermsFileAtTheTipIsRefusedNamedAndNothingIsWritten(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theTermsFileInstalledIsTheCommittedBlobAtTheTipNotTheWorkingTree() throws Exception {
        ProvisionTermsScenarios.theTermsFileInstalledIsTheCommittedBlobAtTheTipNotTheWorkingTree(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aTermsFileThatReadsBackDifferentFromTheBlobIsAFailureAndNoLedgerLineIsAppended() throws Exception {
        ProvisionTermsScenarios.aTermsFileThatReadsBackDifferentFromTheBlobIsAFailureAndNoLedgerLineIsAppended(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aRerunWhoseEveryStepIsSkippedAppendsNoLedgerLine() throws Exception {
        ProvisionTermsScenarios.aRerunWhoseEveryStepIsSkippedAppendsNoLedgerLine(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aRerunWithOneInstalledTermsByteChangedRestoresTheBlobAndAppendsOneLine() throws Exception {
        ProvisionTermsScenarios.aRerunWithOneInstalledTermsByteChangedRestoresTheBlobAndAppendsOneLine(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aNewTipThatChangesNoInstalledByteIsStillAMoveWithOneLedgerLine() throws Exception {
        ProvisionTermsScenarios.aNewTipThatChangesNoInstalledByteIsStillAMoveWithOneLedgerLine(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aMissingInstalledLibFileAtTheLedgeredTipIsDriftAndRefused() throws Exception {
        ProvisionTermsScenarios.aMissingInstalledLibFileAtTheLedgeredTipIsDriftAndRefused(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theRequiredHostRegisterHoldsTheTermsRowOwnedByTemper() throws Exception {
        ProvisionTermsScenarios.theRequiredHostRegisterHoldsTheTermsRowOwnedByTemper(ProvisionFixture.SCRIPT, work);
    }

    @ParameterizedTest(name = "--tip {0}")
    @ValueSource(strings = {"main", "HEAD", "abc1234", "ABCDEF0123456789ABCDEF0123456789ABCDEF01", "0123456789abcdef0123456789abcdef0123456"})
    void aTipThatIsNotFortyLowercaseHexIsAUsageErrorAndNothingIsWritten(String tip) throws Exception {
        ProvisionTermsScenarios.aTipThatIsNotFortyLowercaseHexIsAUsageErrorAndNothingIsWritten(ProvisionFixture.SCRIPT, work, tip);
    }

    @Test
    void aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens() throws Exception {
        ProvisionTermsScenarios.aFailedSshdCheckIsAFailureNamingTheDropInAndNoReloadHappens(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aDropInThatDoesNotSelectTheRootOwnedKeyFileIsAFailureAndNoReloadHappens() throws Exception {
        ProvisionTermsScenarios.aDropInThatDoesNotSelectTheRootOwnedKeyFileIsAFailureAndNoReloadHappens(ProvisionFixture.SCRIPT, work);
    }

    @ParameterizedTest(name = "an earlier Match sets {0}")
    @ValueSource(strings = {"allowtcpforwarding yes", "allowstreamlocalforwarding yes", "clientaliveinterval 0", "clientalivecountmax 30", "permittunnel yes", "permituserrc yes"})
    void anEarlierMatchThatOverridesAnEffectiveValueIsAFailureAndIsRestored(String override) throws Exception {
        var kv = override.split(" ");

        ProvisionTermsScenarios.anEarlierMatchThatOverridesAnEffectiveValueIsAFailureAndIsRestored(ProvisionFixture.SCRIPT, work, kv[0], kv[1]);
    }

    @Test
    void aTermsRestoreLeavesTheRowsSeedHostRewrittenAlone() throws Exception {
        ProvisionTermsScenarios.aTermsRestoreLeavesTheRowsSeedHostRewrittenAlone(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aDropInThatChangesRootsSettingsIsAFailureAndIsRestored() throws Exception {
        ProvisionTermsScenarios.aDropInThatChangesRootsSettingsIsAFailureAndIsRestored(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aDropInThatCannotBeRemovedAgainIsAFailureThatSaysSo() throws Exception {
        ProvisionTermsScenarios.aDropInThatCannotBeRemovedAgainIsAFailureThatSaysSo(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aDropInThatChangesTheOwnersLoginUsersSettingsIsAFailureAndIsRestored() throws Exception {
        ProvisionTermsScenarios.aDropInThatChangesTheOwnersLoginUsersSettingsIsAFailureAndIsRestored(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aTermsRestoreAfterSeedHostRewroteTheRowsRecordsTheRewrittenRowsMd5() throws Exception {
        ProvisionTermsScenarios.aTermsRestoreAfterSeedHostRewroteTheRowsRecordsTheRewrittenRowsMd5(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aOneStepChangeAppendsOneLine() throws Exception {
        ProvisionTermsScenarios.aOneStepChangeAppendsOneLine(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aStopBetweenTheEtcWriteAndTheLedgerAppendIsHealedByTheRerun() throws Exception {
        ProvisionTermsScenarios.aStopBetweenTheEtcWriteAndTheLedgerAppendIsHealedByTheRerun(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aLedgerAppendThatFailsFailsTheRun() throws Exception {
        ProvisionTermsScenarios.aLedgerAppendThatFailsFailsTheRun(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void rowsThatReadBackAsOtherBytesThanTheTipInstallsAreAFailureAndNoLedgerLineIsAppended() throws Exception {
        ProvisionTermsScenarios.rowsThatReadBackAsOtherBytesThanTheTipInstallsAreAFailureAndNoLedgerLineIsAppended(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void theRequiredHostRegisterHoldsTheSeedHostRowOwnedByS2() throws Exception {
        ProvisionTermsScenarios.theRequiredHostRegisterHoldsTheSeedHostRowOwnedByS2(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aSeedHostThatRewritesTheRowsInTheSameRunIsFollowedByALineCarryingTheRewrittenMd5() throws Exception {
        ProvisionTermsScenarios.aSeedHostThatRewritesTheRowsInTheSameRunIsFollowedByALineCarryingTheRewrittenMd5(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void anAbsentSudoUserIsRefusedBeforeAnyWrite() throws Exception {
        ProvisionTermsScenarios.anAbsentSudoUserIsRefusedBeforeAnyWrite(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aSudoUserThatIsTemperIsRefusedBeforeAnyWrite() throws Exception {
        ProvisionTermsScenarios.aSudoUserThatIsTemperIsRefusedBeforeAnyWrite(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aSudoUserThatIsRootIsRefusedBeforeAnyWrite() throws Exception {
        ProvisionTermsScenarios.aSudoUserThatIsRootIsRefusedBeforeAnyWrite(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aRowsRewriteAfterTheLastLineIsRecordedByTheRerun() throws Exception {
        ProvisionTermsScenarios.aRowsRewriteAfterTheLastLineIsRecordedByTheRerun(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aSeedHostLineAfterTheLastProvisionLineGetsAProvisionLineAfterIt() throws Exception {
        ProvisionTermsScenarios.aSeedHostLineAfterTheLastProvisionLineGetsAProvisionLineAfterIt(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aRunWhoseSeedHostRewroteTheRowsStillSucceeds() throws Exception {
        ProvisionTermsScenarios.aRunWhoseSeedHostRewroteTheRowsStillSucceeds(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aRestoreStoppedBeforeItsAppendRerunsToSkipAndTheLastLineStillDescribesTheInstalledBytes() throws Exception {
        ProvisionTermsScenarios.aRestoreStoppedBeforeItsAppendRerunsToSkipAndTheLastLineStillDescribesTheInstalledBytes(ProvisionFixture.SCRIPT, work);
    }
}

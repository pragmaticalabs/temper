package org.pragmatica.temper.dist.provision;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;


/// C-B5-LEDGER-VALUES-R: the scenarios live in [ProvisionTermsScenarios] so the mutant test runs the same assertions against mutants. One behaviour per test.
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
    void aRerunAtANewTipThatChangesNoHostByteAppendsNoLedgerLine() throws Exception {
        ProvisionTermsScenarios.aRerunAtANewTipThatChangesNoHostByteAppendsNoLedgerLine(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aRerunThatHealsAMissingInstalledFileAppendsOneLine() throws Exception {
        ProvisionTermsScenarios.aRerunThatHealsAMissingInstalledFileAppendsOneLine(ProvisionFixture.SCRIPT, work);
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

    @Test
    void aTermsRestoreLeavesTheRowsSeedHostRewrittenAlone() throws Exception {
        ProvisionTermsScenarios.aTermsRestoreLeavesTheRowsSeedHostRewrittenAlone(ProvisionFixture.SCRIPT, work);
    }
}

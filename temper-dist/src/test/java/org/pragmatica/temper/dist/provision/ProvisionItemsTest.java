package org.pragmatica.temper.dist.provision;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;


/// Items 1-5, 8 and 10 of fixlist-bb5-r1 (6, 7 and 9 live in `ProvisionMutantTest` and `ProvisionTest`). Each test names the failure input of its item.
class ProvisionItemsTest {
    @TempDir
    Path work;

    // ---- item 1: the subuid/subgid range never overlaps an existing range ------------------------------------------------

    @ParameterizedTest(name = "another user holds 100000-165535 in {0}")
    @ValueSource(strings = {"etc/subuid", "etc/subgid", "both"})
    void aRangeAnotherUserHoldsIsNeverGivenToTemper(String holder) throws Exception {
        ProvisionScenarios.rangeNeverOverlaps(holder, ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aStaleTemperRangeWithNoUidIsNotAcceptedAsOurs() throws Exception {
        ProvisionScenarios.staleRangeRefused(ProvisionFixture.SCRIPT, work);
    }

    // ---- item 2: a rerun after seed-host is idempotent ----------------------------------------------------------------------

    @Test
    void aRerunAfterACompleteRunWithARealSeedHostIsASkipNotARefusal() throws Exception {
        ProvisionScenarios.rerunAfterSeedHostSkips(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void aSeedHostThatFailedAfterAPartialWriteIsResumedNotRefused() throws Exception {
        ProvisionScenarios.failedSeedHostResumes(ProvisionFixture.SCRIPT, work);
    }

    /// [guess: the done-marker for seed-host is a ledger line past line 1 (facts guess 1); a seed-host that exits 0 and leaves none is not done.]
    @Test
    void aSeedHostThatExitsZeroAndLeavesNoResultIsNotDone() throws Exception {
        ProvisionScenarios.noopSeedHostIsNotDone(ProvisionFixture.SCRIPT, work);
    }

    // ---- item 3: the open conflicts fail closed ----------------------------------------------------------------------------------

    static Stream<String> openConflicts() {
        return Stream.of("rows: pre row carries <A>", "rows: own row carries <A>", "rows: indented act carries <A>", "rows: act row names aether", "rows: red row names aether",
                         "rows: action row names aether", "rows: breaks row names AETHER", "hosts.map: names aether", "hosts.map: names AETHER");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("openConflicts")
    void anOpenConflictInTheSourceIsRefusedBeforeAnyAct(String input) throws Exception {
        ProvisionScenarios.openConflictRefused(input, ProvisionFixture.SCRIPT, work);
    }

    // ---- item 4: "ours" is a provisioner record that names the uid, not a GECOS string -------------------------------------

    @Test
    void aTemperWithOurGecosAndALockedShadowButNoRecordIsRefused() throws Exception {
        ProvisionScenarios.lookalikeTemperRefused(ProvisionFixture.SCRIPT, work);
    }

    @ParameterizedTest(name = "uid {0} replaced by another uid with the same GECOS")
    @ValueSource(strings = {"temper", "tpc"})
    void aUidThatIsNotTheOneRecordedIsRefusedOnARerun(String name) throws Exception {
        ProvisionScenarios.replacedUidRefused(name, ProvisionFixture.SCRIPT, work);
    }

    // ---- item 5: the sudo target is the plan's path ------------------------------------------------------------------------------

    @Test
    void theSudoTargetIsThePlanPathAndHoldsTheBroker() throws Exception {
        ProvisionScenarios.sudoTargetIsThePlanPath(ProvisionFixture.SCRIPT, work);
    }

    // ---- item 8: a foreign state is refused, per input ---------------------------------------------------------------------------

    static Stream<String> foreignInputs() {
        return ProvisionScenarios.FOREIGN.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("foreignInputs")
    void aForeignStateIsRefusedWithNothingWritten(String input) throws Exception {
        ProvisionScenarios.foreignRefused(input, ProvisionFixture.SCRIPT, work);
    }

    // ---- item 10: the seed-host skip rule, checked on the ledger text and not on the fake --------------------------------

    @Test
    void seedHostRunsWhenTheLedgerHasOnlyLineOne() throws Exception {
        ProvisionScenarios.seedHostRunsWhenTheLedgerHasOnlyLineOne(ProvisionFixture.SCRIPT, work);
    }

    @Test
    void seedHostIsSkippedWhenTheLedgerHoldsASeedHostLine() throws Exception {
        ProvisionScenarios.seedHostIsSkippedOnASeedHostLine(ProvisionFixture.SCRIPT, work);
    }

    /// [guess: only a seed-host line counts; any ledger appender between steps 10 and 12 must not make the rerun SKIP seed-host (L1 F5).]
    @Test
    void aLedgerLineThatSeedHostDidNotWriteIsNotSeedHostDone() throws Exception {
        ProvisionScenarios.otherAppenderIsNotSeedHostDone(ProvisionFixture.SCRIPT, work);
    }
}

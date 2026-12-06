package org.pragmatica.temper.dist;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;


/// `ops/bb/bb-mutate --batch` run for real against a throwaway git checkout, with a fake `$HOME/tools/bb-build` that fabricates
/// surefire XML per module (`bb/fake-bb-build.py`). Module B depends on A, so a red A leaves B's tests unrun, the defect that
/// made a batch read SURVIVED for a mutant whose tests never ran. The installed tool before the fix (`bb/bb-mutate.prev`) is run
/// on the same scenario as the positive control.
///
/// Probes (each mutation of ops/bb/bb-mutate turns the named test red):
///  - drop the freshness filter (`st_mtime_ns > marker_ns` accepts any XML) -> [#aStaleReport_isNotRun_neverSurvived]
///  - drop `testcases > 0` in `ran` -> [#anEmptyReport_isNotRun_neverSurvived]
///  - exit 0 although a mutant is NOT-RUN -> [#everyMutantNotRun_exitsFive], [#anEmptyReport_isNotRun_neverSurvived]
///  - drop the single re-run of a NOT-RUN batch-mate -> [#aZeroFailureBatch_withAnEmptyReport_isRerunSingly]
///  - #97: `fails` back to `len(fails) > 1 and ...` in the singles condition -> [#aBatchWithAFailure_isRerunSinglyForEveryMember],
///    [#aFailureUnderRcZero_isStillNotCreditedAsABatch], [#aBatchMateBreakingAnotherMutantsTest_isNeverCreditedRed], [#aDownstreamMutant_isCreditedOnlyBySoloRuns]
///  - #97: `compatible()` without the same-file refusal -> [#mutantsOfOneFile_areNeverBatched]
///  - #97: a constant `credited` -> [#aZeroFailureBatch_isCreditedAsABatch], [#aLoneMutant_isRunWithoutFae]
///  - drop the expected-class test in `ran` -> [#aReportOfAnotherClass_isNotRun_neverSurvived]
///  - #97 review: a CALL-REFUSED credited `credit` (group site) or `credited` (finish site) -> [#aRefusedBatch_isCreditedDash],
///    [#aRefusedLoneMutant_isCreditedDash], [#aRefusedSingleAfterAFailingBatch_isCreditedDash]
///  - #97 review: `compatible()` comparing raw file strings -> [#aSecondSpellingOfAFile_isNeverBatched]
///  - #97 review: an APPLY-INVALID batch recorded instead of re-run singly -> [#anAliasedMutant_isFoundByThePreflight_andTheTreeStaysClean]
///  - drop `rc != 0` from the singles condition -> [#aBatchWithANonZeroRcAndNoFailure_isRerunSingly]
///  - drop `compile_err` from the singles condition -> [#aBatchWithACompilerErrorInItsLog_isRerunSingly]
///  - `rec` defaulting `credited` to `solo` -> [#aMutantWhoseFindTextIsAbsent_refusesTheWholeBatch_beforeAnyBuild], [#aRunAbortedByTheQueueWait_leavesTheRestNotRunCreditedDash]
///  - a TIMEOUT credited `batch` (lone, or singly after a batch) -> [#aLoneTimeout_isCreditedSolo], [#aTimeoutInABatch_isRerunSinglyAndEachCreditedSolo]
///  - #100: a solo build failing only unlisted tests recorded SURVIVED (`elif fails` -> SURVIVED) -> [#aSoloMutantBreakingOnlyAnUnlistedTest_isKilledElsewhere_namingTheTest],
///    [#aBatchMemberBreakingOnlyAnUnlistedTest_isKilledElsewhere_creditedSolo], [#aBatchMateBreakingAnotherMutantsTest_isNeverCreditedRed]
///  - #100: the `elif fails` branch taken without a failure (`else`) -> [#aZeroFailureSoloBuild_stillReadsSurvived]
///  - #100: the detail without the failing tests' names -> [#aSoloMutantBreakingOnlyAnUnlistedTest_isKilledElsewhere_namingTheTest]
///  - #100: the verdict without the flake note -> [#theKilledElsewhereTally_andTheFlakeNote_showInTheSummaryAndTheResults]
///  - #100: the detail truncated to fewer than five failing tests (`fails[:5]` -> `fails[:1]`) -> [#aSoloMutantBreakingSixUnlistedTests_namesTheFirstFiveInTheDetail_andAllSixInAllFailures]
///  - #100: the detail's tail (expect-list hint, flake note) dropped -> [#aSoloMutantBreakingOnlyAnUnlistedTest_isKilledElsewhere_namingTheTest]
///  - #100: the summary line without the KILLED-ELSEWHERE count or note -> [#theKilledElsewhereTally_andTheFlakeNote_showInTheSummaryAndTheResults]
///  - results.tsv header columns reordered -> [#resultsTsv_headerNamesTheColumnsInRowOrder]
///  - #112: bb-build's `-pl` without `-am` check dropped (the real bb-build, not the fake, runs in its row) -> [#aBuildWithoutAm_withASiblingNotInstalled_stopsAtTheControl_withBbBuildsRefusal]
///  - #135: die() without abort_results, or abort_results never writing -> every ABORTED row below, [#aPreflightRefusal_leavesAbortedResults_andReplacesAStaleOne]
///  - #135: the spec read back to a bare `json.load(open(...))` -> [#aMissingSpec_leavesAbortedResults_exitTwo], [#aSpecThatIsNotJson_leavesAbortedResults],
///    [#aSpecWithoutMutations_leavesAbortedResults], [#aSpecWithAnEntryThatIsNotAnObject_leavesAbortedResults]
///  - #135: the top-level handler for an unforeseen exception dropped -> [#anUnforeseenException_leavesAbortedResults_withTheTraceback]
///  - #135: the `--timeout` argument error left to float() -> [#aTimeoutThatIsNotANumber_leavesAbortedResults]
///  - #135: the SIGTERM handler dropped -> [#aDriverTerminatedBeforeItsFirstFlush_leavesAbortedResults]
///  - #135: `abort_results` ignoring FLUSHED -> [#aRunAbortedByTheQueueWait_leavesTheRestNotRunCreditedDash] (results.md of a flushed run stays)
///  - #135: the duplicate-ids check dropped -> [#duplicateIds_leaveAbortedResults]
class BbMutateIT {
    private static final Path TOOL = BbFixtures.OPS_BB.resolve("bb-mutate");

    @TempDir
    Path dir;

    private Path home;
    private Path co;

    @BeforeEach
    void checkout() throws Exception {
        assumeTrue(has("python3") && has("git"), "bb-mutate is python3 and drives git");
        dir = dir.toRealPath();
        home = Files.createDirectories(dir.resolve("home"));
        co = dir.resolve("work/co/t-x");
        var fake = BbFixtures.executable(home.resolve("tools/bb-build"), resource("fake-bb-build.py"));

        assertThat(fake).exists();
        sh("""
           set -e
           mkdir -p "%1$s" && cd "%1$s"
           git init -q . && mkdir .mvn
           echo "-Dmaven.repo.local=$PWD/.m2-local" > .mvn/maven.config
           printf '.bb/\\ntarget/\\n.m2-local/\\n' > .gitignore
           for m in A B C; do mkdir -p $m/src; printf 'ok\\nko\\n' > $m/src/f.txt; done
           git add -A && git -c user.name=t -c user.email=t@t commit -qm init
           git init -q --bare "%2$s" && git remote add origin "%2$s" && git push -q origin HEAD:refs/heads/main && git fetch -q origin
           git checkout -q --detach
           """.formatted(co, dir.resolve("remote.git")));
    }

    /// B depends on A. The batch turns A red, so B never runs in it. The batch has a failure, so both members are re-run singly and
    /// credited solo. The old tool read the same batch as B SURVIVED (see [#theOldTool_readsADownstreamMutantAsSurvived]).
    @Test
    void aDownstreamMutant_isCreditedOnlyBySoloRuns() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"), mutation("mB", "B", "BTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED").containsEntry("mB", "RED");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mB", "solo");
        assertThat(out.rc()).isZero();
        assertThat(builds()).containsExactly("[] false",

        // control
        "[A,B] true",

        // the batch, with -fae
        "[A] false",

        // mA singly
        "[B] false");  // mB singly
        assertThat(out.log()).contains("batch mA+mB ambiguous -> re-running singly");
    }

    @Test
    void theOldTool_readsADownstreamMutantAsSurvived() throws Exception {
        var out = batchWith(resource("bb-mutate.prev"),
                            modules(null),
                            mutation("mA", "A", "ATest", "MUT"),
                            mutation("mB", "B", "BTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED").containsEntry("mB", "SURVIVED");
    }

    /// #189: the report directories are the definition in the bb-queue-lib.sh beside the script, nothing spelled in bb-mutate. The same tool text
    /// staged beside the real lib reads the fake's `surefire-reports` (mA RED); beside a lib that defines only `x-reports` the control build
    /// leaves no report it reads and the batch stops at the control (rc 2, "xml=0"). Mutation: the read of the definition removed or replaced
    /// by a list in bb-mutate -> red.
    @Test
    void theLibsDefinition_decidesWhichReportDirectoriesAreRead() throws Exception {
        var lib = Files.readString(BbFixtures.OPS_BB.resolve("bb-queue-lib.sh"));

        Files.writeString(dir.resolve("bb-queue-lib.sh"), lib);
        var real = batchWith(Files.readString(TOOL), modules(null), mutation("mA", "A", "ATest", "MUT"));

        Files.writeString(dir.resolve("bb-queue-lib.sh"), lib.replaceAll("(?m)^BB_REPORT_DIRS=.*$", "BB_REPORT_DIRS='x-reports'"));
        var staged = runBatch(Files.writeString(dir.resolve("staged-bb-mutate"), Files.readString(TOOL)), modules(null), mutation("mA", "A", "ATest", "MUT"));

        assertThat(real.outcomes()).containsEntry("mA", "RED");
        assertThat(staged.rc()).as(staged.stdout() + staged.stderr()).isEqualTo(2);
        assertThat(staged.stdout() + staged.stderr()).contains("control failed").contains("xml=0");
    }

    /// A report of the right module that holds no testcases is no evidence: NOT-RUN in the batch, still NOT-RUN singly, tallied apart.
    @Test
    void anEmptyReport_isNotRun_neverSurvived() throws Exception {
        var out = batch(modules("zero"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN").containsEntry("mC", "RED");
        assertThat(out.rc()).as("mixed: one mutant still NOT-RUN").isEqualTo(5);
        assertThat(builds()).as("control, the batch (it has a failure), then one solo run each").hasSize(4);
        assertThat(out.stdout()).contains("NOT-RUN=1").contains("RED=1").doesNotContain("SURVIVED");
        assertThat(out.md()).contains("neither detected nor survived");
    }

    @Test
    void aReportOfAnotherClass_isNotRun_neverSurvived() throws Exception {
        var out = batch(modules("otherclass"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN").containsEntry("mC", "RED");
        assertThat(out.rc()).isEqualTo(5);
    }

    /// Every mutant NOT-RUN (nothing detected, nothing survived): a caller that checks only rc must not read it as a pass.
    @Test
    void everyMutantNotRun_exitsFive() throws Exception {
        var out = batch(modules("zero"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsOnlyKeys("mA").containsEntry("mA", "NOT-RUN");
        assertThat(out.rc()).isEqualTo(5);
        assertThat(out.stdout()).contains("NOT-RUN=1");
    }

    /// A module whose report was written before the build (the control's) is stale: not evidence for the mutant's build.
    @Test
    void aStaleReport_isNotRun_neverSurvived() throws Exception {
        var out = batch(modules("stale"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN").containsEntry("mC", "RED");
        assertThat(out.rc()).isEqualTo(5);
    }

    /// Independent modules that all run and no test fails anywhere: one batch, every member credited from it (`batch`), no re-run.
    @Test
    void aZeroFailureBatch_isCreditedAsABatch() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "fine"), mutation("mC", "C", "CTest", "fine"));

        assertThat(out.outcomes()).containsEntry("mA", "SURVIVED").containsEntry("mC", "SURVIVED");
        assertThat(out.credited()).containsEntry("mA", "batch").containsEntry("mC", "batch");
        assertThat(out.rc()).isZero();
        assertThat(builds()).containsExactly("[] false", "[] true");
        assertThat(out.md()).contains("| id | outcome | credited | expected failed |");
    }

    /// t3031g shape: one failure in the batch hits mA; mC reads "SURVIVED, failures none of which were expected" from that same build.
    /// A batch with any failure is not credited: every member is re-run singly, so mC's verdict comes from a build without mA's kill.
    @Test
    void aBatchWithAFailure_isRerunSinglyForEveryMember() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "fine"));

        assertThat(out.outcomes()).containsEntry("mA", "RED").containsEntry("mC", "SURVIVED");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "solo");
        assertThat(out.rc()).isZero();
        assertThat(builds()).containsExactly("[] false", "[A] true", "[A] false", "[] false");
        assertThat(out.md()).doesNotContain("failures none of which were expected");
    }

    /// A failing testcase under rc 0 (testFailureIgnore) is a failure all the same: the batch is not credited, every member runs solo.
    @Test
    void aFailureUnderRcZero_isStillNotCreditedAsABatch() throws Exception {
        var out = batch(modules(null).replace("{\"modules\"", "{\"ignoreFailures\":true,\"modules\""),
                        mutation("mA", "A", "ATest", "MUT"),
                        mutation("mC", "C", "CTest", "fine"));

        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "solo");
        assertThat(builds()).containsExactly("[] false", "[A] true", "[A] false", "[] false");
    }

    /// #97 false RED: mC's change (file C) breaks ATest#t1, a test of mA's expected class; mA's own change is inert. The batch has exactly
    /// one failure and it matches mA's expectation, so the old tool credited mA RED from it. Solo, mA survives; mC's expected CTest passes
    /// and only the unexpected ATest#t1 fails, so mC is KILLED-ELSEWHERE (#100), not SURVIVED (a batch-mate's kill is never another mutant's RED).
    @Test
    void aBatchMateBreakingAnotherMutantsTest_isNeverCreditedRed() throws Exception {
        var out = batch("""
                        {"modules":[{"name":"C","class":"CTest","cases":["t1"],"fault":"inert"},
                                     {"name":"A","class":"ATest","cases":["t1","t2"],"breaks":["C"]}]}""",
                        mutation("mA", "A", "ATest", "fine"),
                        mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "SURVIVED").containsEntry("mC", "KILLED-ELSEWHERE");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "solo");
        assertThat(builds()).containsExactly("[] false", "[C] true", "[] false", "[C] false");
        assertThat(out.md()).contains("failures none of which were expected: ATest#t1");
    }

    /// Scenario: C's change breaks ATest#t1 (outside the mutant's expect list CTest); C's own tests pass.
    private static final String C_BREAKS_ATEST = """
        {"modules":[{"name":"C","class":"CTest","cases":["t1"],"fault":"inert"},
                     {"name":"A","class":"ATest","cases":["t1","t2"],"breaks":["C"]}]}""";

    /// C's mutation breaks the first six testcases of A's one suite; the case names are out of alphabetical order, so the report order shows
    private static final String SIX_BROKEN = """
        {"modules":[{"name":"C","class":"CTest","cases":["t1"],"fault":"inert"},
                     {"name":"A","class":"ATest","cases":["t3","t1","t6","t2","t5","t4"],"breaks":["C"],"failN":6}]}""";

    /// #100 (row a): a lone mutant whose build fails only an unlisted test is detected, so not SURVIVED: KILLED-ELSEWHERE, the detail naming
    /// the test. The old tool read it SURVIVED, hiding a detection behind a wrong expect list.
    @Test
    void aSoloMutantBreakingOnlyAnUnlistedTest_isKilledElsewhere_namingTheTest() throws Exception {
        var out = batch(C_BREAKS_ATEST, mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsOnlyKeys("mC").containsEntry("mC", "KILLED-ELSEWHERE");
        assertThat(out.credited()).containsEntry("mC", "solo");
        assertThat(out.rc()).as("the exit code is unchanged: not NOT-RUN").isZero();
        assertThat(out.detail("mC")).contains("ATest#t1");
        assertThat(out.detail("mC")).as("the detail's tail: the expect-list hint and the flake note")
                  .contains("expect list wrong or incomplete")
                  .contains("one green control does not rule out a flake of that test");
        assertThat(builds()).containsExactly("[] false", "[C] false");
    }

    /// #100 (row e): the detail names the first five failing testcases, in report order, and no more; the all_failures column keeps all six.
    @Test
    void aSoloMutantBreakingSixUnlistedTests_namesTheFirstFiveInTheDetail_andAllSixInAllFailures() throws Exception {
        var out = batch(SIX_BROKEN, mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mC", "KILLED-ELSEWHERE");
        assertThat(out.detail("mC")).contains("ATest#t3,ATest#t1,ATest#t6,ATest#t2,ATest#t5;")
                  .doesNotContain("ATest#t4");
        assertThat(out.allFailures("mC")).isEqualTo("ATest#t3,ATest#t1,ATest#t6,ATest#t2,ATest#t5,ATest#t4");
    }

    /// #100 (row b): zero failing testcases is the only SURVIVED, and its detail stays empty.
    @Test
    void aZeroFailureSoloBuild_stillReadsSurvived() throws Exception {
        var out = batch(C_BREAKS_ATEST, mutation("mC", "C", "CTest", "fine"));

        assertThat(out.outcomes()).containsOnlyKeys("mC").containsEntry("mC", "SURVIVED");
        assertThat(out.credited()).containsEntry("mC", "solo");
        assertThat(out.detail("mC")).isEmpty();
        assertThat(out.stdout()).contains("SURVIVED=1").doesNotContain("KILLED-ELSEWHERE");
        assertThat(out.md()).doesNotContain("KILLED-ELSEWHERE");
    }

    /// #100 (row c): the summary line counts KILLED-ELSEWHERE apart from RED and SURVIVED and says one green control does not rule out a
    /// flake; results.md carries the outcome in the row and the same note in the verdict; the TSV row carries it too.
    @Test
    void theKilledElsewhereTally_andTheFlakeNote_showInTheSummaryAndTheResults() throws Exception {
        var out = batch(C_BREAKS_ATEST, mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.stdout()).contains("KILLED-ELSEWHERE=1").doesNotContain("RED=").doesNotContain("SURVIVED=");
        assertThat(out.stdout()).contains("one green control does not rule out a flake");
        assertThat(out.md()).contains("| mC | KILLED-ELSEWHERE | solo |");
        assertThat(out.md()).contains("KILLED-ELSEWHERE = a solo build failed only tests outside the mutant's expect list")
                  .contains("one green control does not rule out a flake of that test, so re-run once");
        assertThat(out.tsvRow("mC")).startsWith("mC\tKILLED-ELSEWHERE\tsolo\t");
    }

    /// #100 (row d): a batch with a failure is re-run singly; its member that breaks only an unlisted test reads KILLED-ELSEWHERE, credited
    /// solo, while its inert batch-mate (which would have been blamed for nothing) is a plain SURVIVED.
    @Test
    void aBatchMemberBreakingOnlyAnUnlistedTest_isKilledElsewhere_creditedSolo() throws Exception {
        var out = batch(C_BREAKS_ATEST, mutation("mC", "C", "CTest", "MUT"), mutation("mA", "A", "ATest", "fine"));

        assertThat(out.outcomes()).containsEntry("mC", "KILLED-ELSEWHERE").containsEntry("mA", "SURVIVED");
        assertThat(out.credited()).containsEntry("mC", "solo").containsEntry("mA", "solo");
        assertThat(out.detail("mC")).contains("ATest#t1");
        assertThat(out.log()).contains("ambiguous -> re-running singly");
        assertThat(builds()).containsExactly("[] false", "[C] true", "[C] false", "[] false");
    }

    /// Two mutants of one file are never in one batch, even with different `old`, zones and expected classes.
    @Test
    void mutantsOfOneFile_areNeverBatched() throws Exception {
        var out = batch(modules(null),
                        mutation("m1", "A", "ATest", "fine"),
                        """
                            {"id":"m2","file":"A/src/f.txt","kind":"lit","old":"ko","new":"fine","expect":["BTest"]}""");

        assertThat(out.outcomes()).containsEntry("m1", "SURVIVED").containsEntry("m2", "SURVIVED");
        assertThat(out.credited()).containsEntry("m1", "solo").containsEntry("m2", "solo");
        assertThat(builds()).containsExactly("[] false", "[] false", "[] false");
    }

    /// A zero-failure batch whose member's module reported no testcases: that member is NOT-RUN in the batch and is re-run singly (still
    /// NOT-RUN); the other member keeps its batch credit.
    @Test
    void aZeroFailureBatch_withAnEmptyReport_isRerunSingly() throws Exception {
        var out = batch(modules("zero"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "fine"));

        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN").containsEntry("mC", "SURVIVED");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "batch");
        assertThat(out.rc()).isEqualTo(5);
        assertThat(builds()).containsExactly("[] false", "[A] true", "[A] false");
        assertThat(out.log()).contains("NOT-RUN in batch (re-running singly): mA");
    }

    /// One module, one mutant: the build is a plain single run (no -fae) and credited.
    @Test
    void aLoneMutant_isRunWithoutFae() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED");
        assertThat(out.credited()).containsEntry("mA", "solo");
        assertThat(out.rc()).isZero();
        assertThat(builds()).containsExactly("[] false", "[A] false");
    }

    /// Issue #46: every bb-build call carries BB_VIA=bb-mutate:<spec basename>:<label>, the label being `control` or the mutant id(s) of the run
    /// (a batch joins them with '+', which the ticket field cannot hold, so '.'); bb-queue shows the label as [mutant <label>].
    @Test
    void everyBuild_carriesBbVia_withTheSpecBasenameAndTheMutantLabel() throws Exception {
        batch(modules(null), mutation("mA", "A", "ATest", "fine"), mutation("mC", "C", "CTest", "fine"));
        assertThat(Files.readAllLines(home.resolve("via.log"))).containsExactly("bb-mutate:spec:control",
                                                                                "bb-mutate:spec:mA.mC");
    }

    /// A spec name or mutant id outside [A-Za-z0-9._-] is cut to it, and the whole value stays within the 64 bytes bb-build accepts.
    @Test
    void bbVia_isSanitizedAndBounded() throws Exception {
        specName = "my spec+v1.json";
        batch(modules(null), mutation("m+A", "A", "ATest", "fine"), mutation("x".repeat(80), "C", "CTest", "fine"));
        var vias = Files.readAllLines(home.resolve("via.log"));

        assertThat(vias).hasSize(2);
        assertThat(vias.get(1)).startsWith("bb-mutate:my.spec.v1:m.A.xxx");
        assertThat(vias).allMatch(v -> v.matches("^[A-Za-z0-9._:-]{1,64}$"));
        assertThat(vias.get(1)).hasSize(64);
    }

    /// No build ran for a refused call (bb-build exited 1 at once), so the verdict is credited `-`, not `batch`: a group of two.
    @Test
    void aRefusedBatch_isCreditedDash() throws Exception {
        var out = batch(withKey(modules(null), "refuseWhen", 2),
                        mutation("mA", "A", "ATest", "MUT"),
                        mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "CALL-REFUSED").containsEntry("mC", "CALL-REFUSED");
        assertThat(out.credited()).containsEntry("mA", "-").containsEntry("mC", "-");
        assertThat(builds()).containsExactly("[] false");
    }

    /// The same for a group of one (the `solo` of the group site).
    @Test
    void aRefusedLoneMutant_isCreditedDash() throws Exception {
        var out = batch(withKey(modules(null), "refuseWhen", 1), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "CALL-REFUSED");
        assertThat(out.credited()).containsEntry("mA", "-");
        assertThat(builds()).containsExactly("[] false");
    }

    /// The batch runs and fails, so each member is re-run singly, and both of those calls are refused: the `finish` site, credited `-` too.
    @Test
    void aRefusedSingleAfterAFailingBatch_isCreditedDash() throws Exception {
        var out = batch(withKey(modules(null), "refuseWhen", 1),
                        mutation("mA", "A", "ATest", "MUT"),
                        mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "CALL-REFUSED").containsEntry("mC", "CALL-REFUSED");
        assertThat(out.credited()).containsEntry("mA", "-").containsEntry("mC", "-");
        assertThat(builds()).containsExactly("[] false", "[A,C] true");
    }

    /// rc 1 with fresh reports, every test green and a clean log: nothing names the cause, so the batch is not credited: each member runs solo.
    @Test
    void aBatchWithANonZeroRcAndNoFailure_isRerunSingly() throws Exception {
        var out = batch(inertModules("rcWhen", "inert", "inert"),
                        mutation("mA", "A", "ATest", "MUT"),
                        mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "SURVIVED").containsEntry("mC", "SURVIVED");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "solo");
        assertThat(builds()).containsExactly("[] false", "[A,C] true", "[A] false", "[C] false");
    }

    /// A compiler error in the log under rc 0 (failOnError=false) with no failing test: the batch is not credited; the member that holds the
    /// error is COMPILE-ERROR solo, its batch-mate is SURVIVED solo from a build without that log.
    @Test
    void aBatchWithACompilerErrorInItsLog_isRerunSingly() throws Exception {
        var out = batch(modules("compileerr"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "fine"));

        assertThat(out.outcomes()).containsEntry("mA", "COMPILE-ERROR").containsEntry("mC", "SURVIVED");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "solo");
        assertThat(builds()).containsExactly("[] false", "[A] true", "[A] false", "[] false");
    }

    /// #167 I1, breaking input 1: a mutant whose find text is absent. The WHOLE batch is refused before any build: no control, no mutant build; its valid neighbour
    /// is NOT-RUN (credited `-`), only the compile preflight of that neighbour ran. Line 5 is an ABORTED marker with verdicts=0/2, never `complete`; exit 2;
    /// stderr and the marker name the failing id and `apply`. Before #167 the batch ran its control and read `complete` (the neighbour SURVIVED).
    @Test
    void aMutantWhoseFindTextIsAbsent_refusesTheWholeBatch_beforeAnyBuild() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules(null),
                        mutation("mA", "A", "ATest", "fine"),
                        """
                            {"id":"mX","file":"C/src/f.txt","kind":"lit","old":"absent","new":"x","expect":["CTest"]}""");

        assertThat(out.rc()).isEqualTo(2);
        assertThat(out.outcomes()).containsEntry("mX", "APPLY-INVALID").containsEntry("mA", "NOT-RUN");
        assertThat(out.credited()).containsEntry("mX", "-").containsEntry("mA", "-");
        assertThat(line5(out.md())).startsWith("ABORTED: refused before the control run")
                                   .contains("1 of 2 mutants do not apply or compile")
                                   .contains("mX (apply: pattern matched 0 times")
                                   .endsWith("verdicts=0/2")
                                   .doesNotContain("complete");
        assertThat(out.stderr()).contains("mX (apply: pattern matched 0 times");
        assertThat(out.detail("mA")).contains("batch refused before the control run: mX");
        assertThat(home.resolve("builds.log")).as("no control and no mutant build").doesNotExist();
        assertThat(compiles()).as("only the applicable mutant was compiled").containsExactly("[] test-compile cp=1");
    }

    /// #167 I1, breaking input 2: a mutant that applies but does not compile. COMPILE-ERROR row naming the compiler's line, refused before any build.
    @Test
    void aMutantThatAppliesButDoesNotCompile_refusesTheBatch_beforeAnyBuild() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules("nocompile"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.rc()).isEqualTo(2);
        assertThat(out.outcomes()).containsEntry("mA", "COMPILE-ERROR");
        assertThat(out.detail("mA")).startsWith("compile preflight: [ERROR] COMPILATION ERROR").contains("cannot find symbol");
        assertThat(line5(out.md())).startsWith("ABORTED: refused before the control run")
                                   .contains("mA (compile: [ERROR] COMPILATION ERROR")
                                   .endsWith("verdicts=0/1");
        assertThat(out.stderr()).contains("mA (compile: [ERROR] COMPILATION ERROR");
        assertThat(home.resolve("builds.log")).doesNotExist();
        assertThat(compiles()).as("the mutant, then the clean tree once: it passes, so the mutant is to blame").containsExactly("[A] test-compile cp=1", "[] test-compile cp=1");
    }

    /// #167 I1, breaking input 3: one good mutant and one bad: refused whole. The good one is NOT-RUN naming the failing id; both were compiled; no build ran.
    @Test
    void aGoodMutantBesideABadOne_isRefusedWithIt() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules("nocompile"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.rc()).isEqualTo(2);
        assertThat(out.outcomes()).containsEntry("mA", "COMPILE-ERROR").containsEntry("mC", "NOT-RUN");
        assertThat(out.detail("mC")).contains("batch refused before the control run: mA");
        assertThat(line5(out.md())).contains("1 of 2 mutants").endsWith("verdicts=0/2");
        assertThat(home.resolve("builds.log")).doesNotExist();
        assertThat(compiles()).containsExactly("[A] test-compile cp=1", "[] test-compile cp=1", "[C] test-compile cp=1");
    }

    /// #167 I1: a bad apply AND a bad compile in one spec are both named (the preflight compiles the applicable ones although it will refuse).
    @Test
    void anApplyFailureAndACompileFailure_areBothNamed() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules("nocompile"),
                        mutation("mA", "A", "ATest", "MUT"),
                        """
                            {"id":"mX","file":"C/src/f.txt","kind":"lit","old":"absent","new":"x","expect":["CTest"]}""");

        assertThat(line5(out.md())).contains("mX (apply:").contains("mA (compile:").contains("2 of 2 mutants");
        assertThat(out.stderr()).contains("mX (apply:").contains("mA (compile:");
    }

    /// #167 I1: a mutant with no expected test is known before the control, so it refuses the batch there (it used to cost a control first).
    @Test
    void aMutantWithNoExpectedTests_refusesTheBatch_beforeTheControl() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules(null),
                        """
                            {"id":"mN","file":"A/src/f.txt","kind":"lit","old":"ok","new":"MUT"}""");

        assertThat(out.outcomes()).containsEntry("mN", "APPLY-INVALID");
        assertThat(out.detail("mN")).isEqualTo("no expected tests declared");
        assertThat(home.resolve("builds.log")).doesNotExist();
    }

    /// #167: bb-build refusing a preflight build ends the run before the control the way a refused control does: exit 2, an ABORTED marker naming the call.
    @Test
    void aPreflightBuildThatBbBuildRefuses_endsTheRun_exitTwo() throws Exception {
        okRcs = List.of(2);
        var out = batch(withKey(modules(null), "refuseCompile", 1), mutation("mA", "A", "ATest", "MUT"));

        assertThat(line5(out.md())).startsWith("ABORTED: compile preflight CALL-REFUSED on mA").endsWith("verdicts=0/1");
        assertThat(home.resolve("builds.log")).doesNotExist();
    }

    /// #167: a preflight build that never starts is no verdict on the mutant: the driver's queue wait ends the run, exit 4 as for a control that never starts.
    /// Mutation: `stop_preflight(4 if res["kind"] in ("ABORT", "TIMEOUT") else 2, ...` -> `stop_preflight(2, ...` -> exit 2 here, red.
    @Test
    void aPreflightBuildThatNeverStarts_endsTheRun_exitFour() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "0.03");
        okRcs = List.of(4);
        var out = batch(withKey(modules(null), "compileNostart", 1), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.rc()).isEqualTo(4);
        assertThat(line5(out.md())).startsWith("ABORTED: compile preflight ABORT on mA").endsWith("; verdicts=0/1");
        assertThat(home.resolve("builds.log")).doesNotExist();
    }

    /// #167: an `-o` in the build's own options stays in the preflight (the control carries it too), and the preflight adds none of its own.
    /// Mutation: add `-o` to compile_args() -> `-o` twice in the call, red.
    @Test
    void aBuildWithItsOwnOfflineOption_isPreflightedWithItOnce() throws Exception {
        buildJson = "{\"pl\":\"A\",\"extra\":[\"-o\",\"-DskipFoo\"]}";
        var out = batch(modules(null), mutation("mA", "A", "ATest", "fine"));

        assertThat(compiles()).containsExactly("[] -pl A -o -DskipFoo test-compile cp=1");
        assertThat(out.rc()).isZero();
    }

    /// #167: the preflight carries the build's own `-pl` and options (no tests, online), once per mutant, and a good batch then runs as before.
    @Test
    void thePreflight_buildsWithTheSpecsOwnModulesAndOptions_oncePerMutant() throws Exception {
        buildJson = "{\"pl\":\"A\",\"extra\":[\"-DskipFoo\"]}";
        var out = batch(modules(null), mutation("mA", "A", "ATest", "fine"), mutation("mC", "C", "CTest", "fine"));

        assertThat(compiles()).containsExactly("[] -pl A -DskipFoo test-compile cp=1", "[] -pl A -DskipFoo test-compile cp=1");
        assertThat(out.rc()).isZero();
        assertThat(builds()).as("the preflight adds no line to the test builds").hasSize(2);
    }

    /// #167 round 1, I1a (a): a spec whose options carry -Dtest/-Dit.test selectors is preflighted WITHOUT them: the real bb-build turns a green build whose selected
    /// classes ran 0 testcases into rc 19, and `test-compile` runs none, so a selector in the preflight refused every such batch (the fake models the rc 19).
    /// Mutation: keep the selectors in compile_args() -> rc 19 read as the mutant's defect, exit 2, red.
    @Test
    void aSpecWithTestSelectors_isPreflightedWithoutThem_andReachesTheControl() throws Exception {
        buildJson = "{\"pl\":\"A\",\"extra\":[\"-Dtest=ATest\",\"-Dit.test=ATest\",\"-DskipFoo\"]}";
        var out = batch(modules(null), mutation("mA", "A", "ATest", "fine"));

        assertThat(out.rc()).isZero();
        assertThat(out.outcomes()).containsEntry("mA", "SURVIVED");
        assertThat(compiles()).containsExactly("[] -pl A -DskipFoo test-compile cp=1");
        assertThat(builds()).as("the control ran").isNotEmpty();
    }

    /// #167 round 1, I1a (b): the preflight resolves dependencies online as the control does: a cold checkout whose .m2-local lacks an artifact the control would
    /// fetch is not refused (the base tool ran the control there and exited 0). Mutation: add `-o` back to compile_args() -> refused, exit 2, red.
    @Test
    void aColdCheckout_isPreflightedOnline_asTheControlIs() throws Exception {
        var out = batch(withKey(modules(null), "coldM2", 1), mutation("mA", "A", "ATest", "fine"));

        assertThat(out.rc()).isZero();
        assertThat(out.outcomes()).containsEntry("mA", "SURVIVED");
        assertThat(compiles()).containsExactly("[] test-compile cp=1");
    }

    /// #167 round 1, I1b: a bb-build infrastructure rc (5 queue wait, 9 cancelled, 19 zero testcases, 137 killed) is no compile verdict: the run is refused
    /// naming the rc, the row is NOT-RUN and nothing reads COMPILE-FAIL / BUILD-FAIL / "do not apply or compile". Mutation: treat any rc != 0 as the mutant's defect -> red.
    @Test
    void aBbBuildInfrastructureRc_refusesNamingTheRc_neverBlamingTheMutant() throws Exception {
        okRcs = List.of(2);
        for (var rc : List.of(5, 9, 19, 137)) {
            var out = batch(withKey(modules(null), "compileRc", rc), mutation("mA", "A", "ATest", "MUT"));

            assertThat(out.outcomes()).as("rc " + rc).containsEntry("mA", "NOT-RUN");
            assertThat(line5(out.md())).as("rc " + rc)
                                       .startsWith("ABORTED: compile preflight UNDECIDED on mA")
                                       .contains("bb-build rc " + rc)
                                       .doesNotContain("do not apply or compile")
                                       .endsWith("verdicts=0/1");
            assertThat(out.stderr()).as("rc " + rc).doesNotContain("compile:");
            assertThat(compiles()).as("rc " + rc + ": no unmutated re-build for an infrastructure rc").hasSize(1);
            assertThat(home.resolve("builds.log")).doesNotExist();
            Files.deleteIfExists(home.resolve("compile.log"));
        }
    }

    /// #167 round 1, I1b: a compile build that fails the same way on the UNMUTATED tree (a compiler error of the base, a dependency that cannot be resolved) says nothing
    /// about the mutant: the preflight re-builds the clean tree once on a failure, and refuses naming that, the row NOT-RUN.
    /// Mutation: skip the unmutated re-build -> the mutant is blamed (COMPILE-ERROR / BUILD-FAIL), red.
    @Test
    void aFailureOfTheUnmutatedTreeToo_isRefusedNamingIt_neverBlamingTheMutant() throws Exception {
        okRcs = List.of(2);
        for (var kind : List.of("compile", "deps", "quiet")) {
            var out = batch("{\"compileBroken\":\"" + kind + "\"," + modules(null).substring(1),
                            mutation("mA", "A", "ATest", "MUT"),
                            mutation("mC", "C", "CTest", "MUT"));

            assertThat(out.outcomes()).as(kind).containsEntry("mA", "NOT-RUN").containsEntry("mC", "NOT-RUN");
            assertThat(line5(out.md())).as(kind)
                                       .startsWith("ABORTED: compile preflight UNDECIDED on mA: the unmutated tree fails the same build")
                                       .doesNotContain("do not apply or compile")
                                       .endsWith("verdicts=0/2");
            assertThat(compiles()).as(kind + ": the mutant, then the clean tree once").containsExactly("[A] test-compile cp=1", "[] test-compile cp=1");
            assertThat(home.resolve("builds.log")).doesNotExist();
            Files.deleteIfExists(home.resolve("compile.log"));
        }
    }

    /// #167 round 1, I1b: the clean tree is re-built ONCE for a batch of several failing mutants, not once per failure.
    /// Mutation: `if not clean:` -> `if True:` -> the clean build twice, red.
    @Test
    void aSecondFailingMutant_doesNotRebuildTheCleanTree() throws Exception {
        okRcs = List.of(2);
        var out = batch(inertModules("k", "nocompile", "nocompile"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "COMPILE-ERROR").containsEntry("mC", "COMPILE-ERROR");
        assertThat(compiles()).containsExactly("[A] test-compile cp=1", "[] test-compile cp=1", "[C] test-compile cp=1");
    }

    /// #167 round 1, I1a: a compiler error in the log under rc 0 (failOnError=false) is a compile defect of the mutant all the same, when the clean tree has none.
    /// Mutation: drop `and not res["compile_err"]` from the preflight's OK test -> the mutant passes, red.
    @Test
    void aCompilerErrorInTheLogUnderRcZero_isACompileErrorOfTheMutant() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules("nocompilequiet"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "COMPILE-ERROR");
        assertThat(line5(out.md())).contains("mA (compile:").endsWith("verdicts=0/1");
        assertThat(home.resolve("builds.log")).doesNotExist();
    }

    /// #167 round 1, I1b: the build of the unmutated tree that bb-build refuses ends the run like any refused preflight build, naming it; the mutant is not blamed.
    /// Mutation: drop the `live(...)` check of that build -> an unhandled error instead, red.
    @Test
    void aCleanTreeBuildThatBbBuildRefuses_endsTheRun_exitTwo() throws Exception {
        okRcs = List.of(2);
        var out = batch(withKey(modules("nocompile"), "refuseClean", 1), mutation("mA", "A", "ATest", "MUT"));

        assertThat(line5(out.md())).startsWith("ABORTED: compile preflight CALL-REFUSED on the unmutated tree").endsWith("verdicts=0/1");
        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN");
    }

    /// #167 round 2 (v168b u06): a spec whose options carry a lifecycle goal (`verify`, `install`) is preflighted with `test-compile` ALONE: the goal would run the
    /// build's tests (and an `install` would publish into .m2-local) under a preflight that must run none.
    /// Mutation: keep the lifecycle words in compile_args() -> `verify install` before `test-compile` in the call, red.
    @Test
    void aSpecWithLifecycleGoals_isPreflightedWithTestCompileAlone() throws Exception {
        buildJson = "{\"pl\":\"A\",\"extra\":[\"verify\",\"-DskipFoo\",\"install\"]}";
        var out = batch(modules(null), mutation("mA", "A", "ATest", "fine"));

        assertThat(compiles()).containsExactly("[] -pl A -DskipFoo test-compile cp=1");
        assertThat(out.rc()).isZero();
    }

    /// #167 round 2 (v168b u19): the preflight is its own build (`test-compile`, label `<id>.compile`), never the spec's test build with the mutant applied.
    /// Mutation: run_build() ignoring the `args` it is given -> the preflight is a test build, no compile.log line and a builds.log line of the mutant, red.
    @Test
    void thePreflight_isNeverATestBuild() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"));

        assertThat(compiles()).containsExactly("[A] test-compile cp=1");
        assertThat(builds()).as("the control, then the mutant: no test build of the preflight").containsExactly("[] false", "[A] false");
        assertThat(out.log()).contains("[mA.compile] bb-build " + co + " test-compile");
    }

    /// #167 round 2 (v168b u03): the preflight leaves the tree as it found it: the control then builds the UNMUTATED tree, and the checkout is clean at the end.
    /// Mutation: drop the restore from the `finally` of compile_check() -> the control builds `[A]`, fails, the run ends exit 2, red.
    @Test
    void thePreflight_restoresTheTreeBeforeTheControl() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.rc()).isZero();
        assertThat(builds().get(0)).as("the control").isEqualTo("[] false");
        assertThat(Files.readString(co.resolve("A/src/f.txt"))).isEqualTo("ok\nko\n");
        sh("test -z \"$(git -C %s status --porcelain)\"".formatted(co));
    }

    /// #167 round 2 (v168b u13-u15): every spelling of "also make dependents/dependencies" in the spec's options makes the build multi-module, so its MUTANT build carries
    /// -Dmaven.test.failure.ignore=true (the -am row above pins `-am`). The control never carries it.
    /// Mutation: drop `-amd`, `--also-make` or `--also-make-dependents` from MULTI_MODULE_OPTS -> no flag on that spelling's mutant build, red.
    @Test
    void everySpellingOfAlsoMake_isAMultiModuleBuild() throws Exception {
        for (var opt : List.of("-amd", "--also-make", "--also-make-dependents")) {
            Files.deleteIfExists(home.resolve("args.log"));
            buildJson = "{\"pl\":\"B\",\"extra\":[\"" + opt + "\"]}";
            var out = batch(TWO_MODULES, mutation("mA", "A", "BTest", "MUT"));
            var args = Files.readAllLines(home.resolve("args.log"));

            assertThat(args.get(0)).as(opt + ": the control keeps its failures fatal").doesNotContain("failure.ignore");
            assertThat(args.get(1)).as(opt).isEqualTo("[A] -pl B test " + opt + " -Dmaven.test.failure.ignore=true");
            assertThat(out.outcomes()).as(opt).containsEntry("mA", "RED");
        }
    }

    /// #167 round 2 (v168b u24): a preflight build that fails with a Maven error that is no compiler error (an enforcer rule) reads BUILD-FAIL, not COMPILE-ERROR,
    /// and carries its [ERROR] line as the reason. The unmutated tree builds, so the mutant is blamed.
    /// Mutation: `"COMPILE-ERROR" if res["compile_err"] else "BUILD-FAIL"` -> always COMPILE-ERROR, red.
    @Test
    void aPreflightFailureThatIsNoCompilerError_isBuildFail_withItsErrorLine() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules("nobuild"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "BUILD-FAIL");
        assertThat(out.detail("mA")).startsWith("compile preflight: [ERROR] Failed to execute goal org.apache.maven.plugins:maven-enforcer-plugin");
        assertThat(line5(out.md())).contains("mA (compile: [ERROR] Failed to execute goal").endsWith("verdicts=0/1");
        assertThat(compiles()).as("the mutant, then the clean tree once").containsExactly("[A] test-compile cp=1", "[] test-compile cp=1");
    }

    /// #167 round 2 (v168b u26): a preflight build that fails with rc 1 and not one [ERROR] line gets a reason all the same: its rc and the missing line.
    /// Mutation: `reason = res["errors"]` without the fallback -> an empty reason, red.
    @Test
    void aPreflightFailureWithNoErrorLine_saysSoInItsReason() throws Exception {
        okRcs = List.of(2);
        var out = batch(modules("quietfail"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "BUILD-FAIL");
        assertThat(out.detail("mA")).isEqualTo("compile preflight: rc=1, no [ERROR] line in the build log");
        assertThat(line5(out.md())).contains("mA (compile: rc=1, no [ERROR] line in the build log)");
        assertThat(out.stderr()).contains("mA (compile: rc=1, no [ERROR] line in the build log)");
    }

    /// #167 round 2 (v168b u27): a preflight build that STARTED and overran --timeout ends the run exit 4, like one that never started (the row above): the kind is TIMEOUT,
    /// not ABORT. Mutation: `stop_preflight(4 if res["kind"] == "ABORT" else 2, ...)` -> exit 2 here, red.
    @Test
    void aPreflightBuildThatOverrunsTheTimeout_endsTheRun_exitFour() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "0.03");
        okRcs = List.of(4);
        var out = batch(withKey(modules(null), "compileHang", 1), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.rc()).isEqualTo(4);
        assertThat(line5(out.md())).startsWith("ABORTED: compile preflight TIMEOUT on mA").endsWith("; verdicts=0/1");
        assertThat(home.resolve("builds.log")).doesNotExist();
        assertThat(Files.readString(co.resolve("A/src/f.txt"))).as("the tree is restored").isEqualTo("ok\nko\n");
    }

    /// #167 round 2 (v168b u02, u29): a mutant that validated on the clean tree but no longer applies when its preflight comes (a build of the checkout changed and
    /// COMMITTED its file meanwhile) is APPLY-INVALID with the APPLY error text, labelled `apply` in the refusal: not the diff guard's text, not `compile`. The valid neighbour
    /// that was compiled before is NOT-RUN. Mutation: `if err: return None, err` of compile_check() -> `if False:` -> the diff guard's text instead (u02); the refused
    /// list's label `apply` -> `compile` for that site -> `mC (compile: ...` in the marker (u29), red.
    @Test
    void aMutantWhoseFileChangedUnderTheRun_isRefusedWithTheApplyError_labelledApply() throws Exception {
        okRcs = List.of(2);
        var out = batch("{\"commitAway\":\"C/src/f.txt\"," + modules(null).substring(1),
                        mutation("mA", "A", "ATest", "MUT"),
                        mutation("mC", "C", "CTest", "fine"));

        assertThat(out.outcomes()).containsEntry("mC", "APPLY-INVALID").containsEntry("mA", "NOT-RUN");
        assertThat(out.detail("mC")).startsWith("mC: pattern matched 0 times at apply time");
        assertThat(line5(out.md())).startsWith("ABORTED: refused before the control run").contains("mC (apply: mC: pattern matched 0 times at apply time")
                                   .doesNotContain("(compile:").endsWith("verdicts=0/2");
        assertThat(home.resolve("builds.log")).doesNotExist();
        assertThat(gitShow(co, "HEAD:C/src/f.txt")).as("the tree holds what its HEAD holds").isEqualTo(Files.readString(co.resolve("C/src/f.txt")));
    }

    /// #167 round 1, I5: a driver terminated (SIGTERM) while a PREFLIGHT build of an applied mutant waits restores the tree before it dies of the signal.
    /// Mutation: drop the restore from on_sigterm -> the file reads `MUT`, red.
    @Test
    void aDriverTerminatedDuringThePreflight_restoresTheTree() throws Exception {
        BbFixtures.executable(home.resolve("tools/bb-build"), "#!/bin/sh\necho ticket=T1\n");

        terminatedWhile("[mA.compile] bb-build exit=0");
    }

    /// #167 round 1, I5: the same during a MUTANT build (the preflight and the control passed through the fake; the mutant's build never ends).
    /// Mutation: drop the restore from on_sigterm -> the file reads `MUT`, red.
    @Test
    void aDriverTerminatedDuringAMutantBuild_restoresTheTree() throws Exception {
        var tools = home.resolve("tools");

        Files.move(tools.resolve("bb-build"), tools.resolve("fake-bb-build"));
        BbFixtures.executable(tools.resolve("bb-build"),
                              """
                              #!/bin/sh
                              case " $* " in *" test-compile "*) exec "$(dirname "$0")/fake-bb-build" "$@";; esac
                              if grep -q MUT "$1/A/src/f.txt"; then echo ticket=T1; exit 0; fi
                              exec "$(dirname "$0")/fake-bb-build" "$@"
                              """);
        Files.writeString(home.resolve("scenario.json"), modules(null));

        terminatedWhile("[mA] bb-build exit=0");
    }

    /// Runs the real driver on one mutant `mA` (A/src/f.txt: ok -> MUT), waits for `marker` in its log, checks the tree holds the mutation, sends SIGTERM,
    /// and asserts the signal's exit (143), a restored file and a clean tree.
    private void terminatedWhile(String marker) throws Exception {
        Files.writeString(dir.resolve(RAW_SPEC), "{\"build\":{},\"mutations\":[" + mutation("mA", "A", "ATest", "MUT") + "]}");
        var out = dir.resolve("out-raw");
        var proc = BbFixtures.process(List.of("python3", TOOL.toString(), co.toString(), dir.resolve(RAW_SPEC).toString(), out.toString()),
                                      Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(), "BB_OWNER", "t"))
                             .redirectErrorStream(true)
                             .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                             .start();
        var deadline = System.nanoTime() + 60_000_000_000L;

        while (!read(out.resolve("bb-mutate.log")).contains(marker) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(read(out.resolve("bb-mutate.log"))).contains(marker);
        assertThat(Files.readString(co.resolve("A/src/f.txt"))).as("the mutation window is open when the signal comes").isEqualTo("MUT\nko\n");
        proc.destroy();
        assertThat(proc.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        assertThat(proc.exitValue()).isEqualTo(143);
        assertThat(Files.readString(co.resolve("A/src/f.txt"))).isEqualTo("ok\nko\n");
        sh("test -z \"$(git -C %s status --porcelain)\"".formatted(co));
    }

    // ---- #162 I2: the end marker is computed from the rows

    /// Every spec row has a verdict: `complete; verdicts=N/M` with N = M.
    @Test
    void aBatchWithAVerdictForEveryRow_endsCompleteWithFullVerdicts() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "fine"));

        assertThat(out.rc()).isZero();
        assertThat(line5(out.md())).endsWith("; complete; verdicts=2/2");
        assertThat(out.stdout()).contains("verdicts=2/2");
    }

    /// #162 I2: a NOT-RUN row (an empty report) makes the marker INCOMPLETE, never `; complete`, and verdicts=1/2.
    @Test
    void aBatchEndingWithANotRunRow_isIncomplete_verdictsBelowM() throws Exception {
        var out = batch(modules("zero"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN").containsEntry("mC", "RED");
        assertThat(out.rc()).isEqualTo(5);
        assertThat(line5(out.md())).endsWith("; INCOMPLETE 1 without verdict (NOT-RUN 1); verdicts=1/2").doesNotContain("; complete");
        assertThat(out.stdout()).contains("verdicts=1/2");
    }

    /// #162 I2: a NO-XML row (the build left no report at all): INCOMPLETE, verdicts=0/1, exit 5.
    @Test
    void aBatchEndingWithANoXmlRow_isIncomplete_verdictsBelowM() throws Exception {
        var out = batch("""
                        {"modules":[{"name":"A","class":"ATest","cases":["t1"],"fault":"stale"}]}""",
                        mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NO-XML");
        assertThat(out.rc()).isEqualTo(5);
        assertThat(line5(out.md())).endsWith("; INCOMPLETE 1 without verdict (NO-XML 1); verdicts=0/1").doesNotContain("; complete");
    }

    /// #162 I2: an APPLY-INVALID row that only the control can know (the expected test is absent from the control run) is INCOMPLETE too.
    @Test
    void aMutantExpectingATestTheControlNeverRan_makesTheMarkerIncomplete() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "NoSuchTest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "APPLY-INVALID").containsEntry("mC", "RED");
        assertThat(out.rc()).isEqualTo(5);
        assertThat(line5(out.md())).endsWith("; INCOMPLETE 1 without verdict (APPLY-INVALID 1); verdicts=1/2");
    }

    // ---- #162 I4: with rc 0 under -Dmaven.test.failure.ignore=true the verdict comes from the fresh XML alone

    private static final String RC_ZERO = "{\"ignoreFailures\":true,\"modules\"";

    private String rcOf(Result out, String id) {
        return out.tsvRow(id).split("\t", -1)[6];
    }

    /// I4(a): a mutant that reddens its expected test under a build whose rc is 0 reads RED, from the failure element of its fresh report; one that
    /// fails only a test outside its expect list reads KILLED-ELSEWHERE. Neither is SURVIVED, and the rc column shows the 0 that did not decide.
    /// Mutation: `elif hit:` -> `elif hit and res["rc"] != 0:` in finish() -> SURVIVED or KILLED-ELSEWHERE here, red.
    @Test
    void aRedMutantWhoseBuildRcIsZero_isRedFromItsXml_neverSurvived() throws Exception {
        var out = batch(modules(null).replace("{\"modules\"", RC_ZERO),
                        mutation("mA", "A", "ATest", "MUT"),
                        mutation("mC", "C", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED").containsEntry("mC", "KILLED-ELSEWHERE");
        assertThat(rcOf(out, "mA")).isEqualTo("0");
        assertThat(rcOf(out, "mC")).isEqualTo("0");
        assertThat(line5(out.md())).endsWith("; complete; verdicts=2/2");
    }

    /// I4: a testcase that threw (an <error> element, no <failure>) is a failing case just as an assertion failure is, with rc 0 too.
    /// Mutation: `or tc.find("error") is not None` -> `or False` in collect_xml() -> the row reads SURVIVED, red.
    @Test
    void aMutantWhoseTestThrew_isRedFromTheErrorElement_withRcZero() throws Exception {
        var out = batch("{\"ignoreFailures\":true,\"modules\":[{\"name\":\"A\",\"class\":\"ATest\",\"cases\":[\"t1\"],\"asError\":true}]}",
                        mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED");
        assertThat(rcOf(out, "mA")).isEqualTo("0");
    }

    /// I4(b): rc 0 and no fresh report at all is NO-XML: never SURVIVED, though nothing failed and the build says success.
    /// Mutation: drop the `elif not res["files"]` branch of finish() -> the row falls through to NOT-RUN or SURVIVED, red.
    @Test
    void aMutantWithRcZeroAndNoFreshXml_isNoXml_neverSurvived() throws Exception {
        var out = batch("{\"ignoreFailures\":true,\"modules\":[{\"name\":\"A\",\"class\":\"ATest\",\"cases\":[\"t1\"],\"fault\":\"stale\"}]}",
                        mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NO-XML");
        assertThat(rcOf(out, "mA")).isEqualTo("0");
        assertThat(line5(out.md())).contains("; INCOMPLETE 1 without verdict (NO-XML 1); verdicts=0/1");
    }

    /// I4(c): a report left by an EARLIER mutant (here with a failure) is not evidence for a later mutant whose build wrote none: m1 is RED, m2 is
    /// NO-XML, never RED from m1's file. Control for the freshness test: m1's own report, written by its build, counts.
    /// Mutation: `os.stat(p).st_mtime_ns > marker_ns` -> `>= 0` in collect_xml() -> m2 reads RED, red.
    @Test
    void aStaleFailingReportOfAnEarlierMutant_isNoEvidenceForALaterOne() throws Exception {
        var out = batch("{\"ignoreFailures\":true,\"modules\":[{\"name\":\"A\",\"class\":\"ATest\",\"cases\":[\"t1\"],\"fault\":\"stale2\"}]}",
                        mutation("m1", "A", "ATest", "MUT"),
                        mutation("m2", "A", "ATest", "MUT2"));

        assertThat(out.outcomes()).containsEntry("m1", "RED").containsEntry("m2", "NO-XML");
    }

    // ---- #162 I3: a two-module reactor whose upstream module goes red

    private static final String TWO_MODULES = """
        {"modules":[{"name":"A","class":"ATest","cases":["t1"]},
                     {"name":"B","deps":["A"],"class":"BTest","cases":["t1"],"breaks":["A"]},
                     {"name":"C","class":"CTest","cases":["t1"]}]}""";

    /// #162 I3, the breaking input: `-pl B -am`; the mutant is in A (upstream), reddens A's test, and its expected test is B's, downstream. Without
    /// -Dmaven.test.failure.ignore=true the red A skipped B and the row read NOT-RUN under `complete` (bigboy mut-v3860d). Now B runs: the row is RED.
    @Test
    void anUpstreamRedInAnAmBuild_stillRunsTheDownstreamModulesExpectedTest() throws Exception {
        buildJson = "{\"pl\":\"B\",\"extra\":[\"-am\"]}";
        var out = batch(TWO_MODULES, mutation("mA", "A", "BTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED");
        assertThat(out.rc()).isZero();
        assertThat(line5(out.md())).endsWith("; complete; verdicts=1/1");
        var args = Files.readAllLines(home.resolve("args.log"));

        assertThat(args.get(0)).as("the control keeps its failures fatal").doesNotContain("failure.ignore");
        assertThat(args.get(1)).isEqualTo("[A] -pl B test -am -Dmaven.test.failure.ignore=true");
    }

    /// #162 I3: a comma list in `pl` is a multi-module selection too.
    @Test
    void aCommaListOfModules_isAMultiModuleBuild() throws Exception {
        buildJson = "{\"pl\":\"A,B\"}";
        batch(TWO_MODULES, mutation("mA", "A", "BTest", "MUT"));

        assertThat(Files.readAllLines(home.resolve("args.log")).get(1)).contains("-Dmaven.test.failure.ignore=true");
    }

    /// #162 I3: a one-module build keeps its failures fatal (the flag would turn its rc 1 into 0 for nothing).
    @Test
    void aSingleModuleBuild_carriesNoIgnoreFlag() throws Exception {
        buildJson = "{\"pl\":\"A\"}";
        batch(modules(null), mutation("mA", "A", "ATest", "MUT"));

        assertThat(Files.readString(home.resolve("args.log"))).doesNotContain("failure.ignore");
    }

    /// #162 I3, `or the row says why`: a module that Maven still skips (upstream failed without a test failure: a non-test build failure) leaves the
    /// row NOT-RUN, and the detail names the skipped module and the failed one, from the Reactor Summary; the marker is INCOMPLETE. C, upstream of
    /// nothing and listed first, ran and left a fresh report (else the row would read NO-XML, a build with no report at all).
    @Test
    void aModuleMavenStillSkips_isNamedInTheNotRunDetail() throws Exception {
        buildJson = "{\"pl\":\"B,C\",\"extra\":[\"-am\"]}";
        var out = batch("""
                        {"modules":[{"name":"C","class":"CTest","cases":["t1"]},
                                     {"name":"A","class":"ATest","cases":["t1"],"fault":"stop"},
                                     {"name":"B","deps":["A"],"class":"BTest","cases":["t1"]}]}""",
                        mutation("mA", "A", "BTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN");
        assertThat(out.detail("mA")).contains("Maven skipped ['B'] after a failure in ['A']");
        assertThat(line5(out.md())).contains("; INCOMPLETE 1 without verdict (NOT-RUN 1); verdicts=0/1");
    }

    /// A build that bb-build's bound runner stopped (.bb/rc 124, #116) reads exactly as one this driver stopped at the bound: same outcome, credit and
    /// detail, in a lone run. Control: the two builds differ (one leaves its rc, the other none), so each path was taken. Mutation: drop the
    /// RC_BOUND branch in run_build -> the stopped build reads as a build without results, red.
    @Test
    void aBuildStoppedByTheBoundRunner_readsAsTheDriversOwnTimeout() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "1");  // a mutated tool that hangs a build ends the row in a minute, not at the default 75
        buildJson = "{\"mutantTimeoutSecs\":1}";
        var driver = batch(modules("hang"), mutation("mA", "A", "ATest", "MUT"));
        var runner = batch(modules("bounded"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(driver.log()).contains("wrote .bb/end and .bb/rc=124 (killed by bb-mutate)");
        assertThat(runner.log()).startsWith(driver.log());  // one log, appended to
        assertThat(runner.log().substring(driver.log().length())).contains("[mA] bb-build exit=0").doesNotContain("KILL").doesNotContain("killed by bb-mutate");
        assertThat(runner.outcomes()).containsEntry("mA", "TIMEOUT").isEqualTo(driver.outcomes());
        assertThat(runner.credited()).containsEntry("mA", "solo").isEqualTo(driver.credited());
        assertThat(runner.detail("mA")).isEqualTo("exceeded 1s from its own Maven start; job killed (counted detected)").isEqualTo(driver.detail("mA"));
        assertThat(runner.rc()).isZero();
    }

    /// A job that exits 124 by itself (no bound hit: its ticket carries job_end=, not bound_hit=) is an ordinary build, as before #116: its reports
    /// are read and, with no failing testcase, it is BUILD-FAIL with its rc, never TIMEOUT (which counts as detected). Control: the build the bound
    /// runner stopped (ticket with bound_hit=) is TIMEOUT, in [#aBuildStoppedByTheBoundRunner_readsAsTheDriversOwnTimeout]. Mutation: drop
    /// `ticket_has(ticket, "bound_hit")` from the RC_BOUND branch -> TIMEOUT here, red.
    @Test
    void aJobsOwnExit124WithoutABoundHit_isBuildFail_neverTimeout() throws Exception {
        killableBuilds();
        buildJson = "{\"mutantTimeoutSecs\":60}";
        var out = batch(modules("exit124"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "BUILD-FAIL");
        assertThat(out.detail("mA")).isEqualTo("rc=124 with no failing testcase");
        assertThat(out.log()).doesNotContain("job killed");
        assertThat(out.rc()).as("BUILD-FAIL is no verdict (#162): exit 5, as the INCOMPLETE marker says").isEqualTo(5);
        assertThat(line5(out.md())).contains("; INCOMPLETE 1 without verdict (BUILD-FAIL 1); verdicts=0/1");
    }

    /// The production order of a stopped build (bb-build writes .bb/rc 124, its waiter then moves the ticket to done/, bb-mutate polls every 5 s):
    /// bb-mutate finds the ticket carrying bound_hit= in done/, never in running/, and still reads TIMEOUT, credited solo. The fake moves the ticket
    /// to done/ before it exits, so the running/ copy is gone when bb-mutate reads. Control: [#aBuildStoppedByTheBoundRunner_readsAsTheDriversOwnTimeout]
    /// leaves the same ticket in running/. Mutation: `ticket_has` reads running/ only (`for state in ("running",)`) -> BUILD-FAIL here, red.
    @Test
    void aBoundHitTicketAlreadyInDone_readsAsTheDriversOwnTimeout() throws Exception {
        buildJson = "{\"mutantTimeoutSecs\":60}";
        var out = batch(modules("boundeddone"), mutation("mA", "A", "ATest", "MUT"));
        var queue = home.resolve("work/queue");

        assertThat(queue.resolve("running/T1")).as("the ticket moved on, as the waiter's to_done leaves it").doesNotExist();
        assertThat(Files.readString(queue.resolve("done/T1"))).contains("bound_hit=");
        assertThat(out.outcomes()).containsEntry("mA", "TIMEOUT");
        assertThat(out.credited()).containsEntry("mA", "solo");
        assertThat(out.detail("mA")).isEqualTo("exceeded 60s from its own Maven start; job killed (counted detected)");
        assertThat(out.rc()).isZero();
    }

    /// --timeout above 16666 min is a bound bb-build refuses (six digits): bb-mutate refuses it at the start, exit 2, one line naming --timeout, no
    /// build queued (the fake bb-build never ran). So is a mutantTimeoutSecs over 999999. Control: 16666 min starts (a build is made).
    /// Mutation: drop the check -> the control build is refused by bb-build instead, with no word of --timeout, red.
    @Test
    void aTimeoutOverSixDigitsOfSeconds_isRefusedAtTheStart_namingTheOption() throws Exception {
        Files.writeString(home.resolve("scenario.json"), modules(null));
        for (var row : List.of(List.of("--timeout", "16667", "{}", "--timeout 16667 min is over 16666 min"),
                               List.of("--timeout", "1", "{\"mutantTimeoutSecs\":1000000}", "build.mutantTimeoutSecs 1000000 is over 999999 s"))) {
            Files.writeString(dir.resolve(specName),
                              "{\"build\":" + row.get(2) + ",\"mutations\":[" + mutation("mA", "A", "ATest", "MUT") + "]}");
            var run = BbFixtures.run(List.of("python3",
                                             TOOL.toString(),
                                             co.toString(),
                                             dir.resolve(specName).toString(),
                                             dir.resolve("out-refused").toString(),
                                             row.get(0),
                                             row.get(1)),
                                     Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(), "BB_OWNER", "t"),
                                     null,
                                     null);

            assertThat(run.rc()).as(run.stderr()).isEqualTo(2);
            assertThat(run.stderr()).contains(row.get(3)).contains("nothing queued");
            assertThat(run.stderr().lines().filter(l -> !l.isBlank()).count()).isEqualTo(1);
            assertThat(home.resolve("builds.log")).doesNotExist();
        }

        extra = List.of("--timeout", "16666");
        buildJson = "{}";
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "RED");
        assertThat(builds()).isNotEmpty();
    }

    /// A mutantTimeoutSecs of exactly 999999 (the most a bound can be) starts: the build is made and its bound is sent as is. Control: 1000000 is
    /// refused in [#aTimeoutOverSixDigitsOfSeconds_isRefusedAtTheStart_namingTheOption]. Mutation: `>` to `>=` in the mutantTimeoutSecs check -> refused
    /// here, red.
    @Test
    void aMutantTimeoutOfExactlySixNines_starts_andIsSentAsIs() throws Exception {
        buildJson = "{\"mutantTimeoutSecs\":999999}";
        var out = batch(modules(null), mutation("mA", "A", "ATest", "MUT"));
        var bounds = Files.readAllLines(home.resolve("bounds.log")).stream().map(line -> line.split(" ")[0]).toList();

        assertThat(out.outcomes()).containsEntry("mA", "RED");
        assertThat(bounds).hasSize(builds().size()).endsWith("999999");
    }

    /// The derived bound (3 x the control's Maven time) is capped at 999999: a control of 400000 s of Maven (the fake clock: its .bb/start reads that
    /// far back) would derive 1200000, over what bb-build accepts, and sends 999999. The Maven time is exactly 400000, not +-1: the fake derives
    /// .bb/start and .bb/end from one clock read (a second boundary during its run cannot add a second; the ops-lib full2 red of 2026-12-05 read 400001). Control: [#aDerivedBound_isThreeTimesTheControlsMavenTime].
    /// Mutation: drop the `min(..., MAX_BOUND)` cap on the derived bound -> 1200000 here, red.
    @Test
    void aDerivedBound_isCappedAtSixNines() throws Exception {
        var out = batch(withKey(modules(null), "mvnSecs", 400000), mutation("mA", "A", "ATest", "MUT"));
        var bounds = Files.readAllLines(home.resolve("bounds.log")).stream().map(line -> line.split(" ")[0]).toList();

        assertThat(out.log()).contains("control maven 400000s; per-mutant bound 999999s");
        assertThat(bounds).hasSize(builds().size()).last().isEqualTo("999999");
    }

    /// Control of [#aDerivedBound_isCappedAtSixNines]: a control of 100 s of Maven derives 300, sent to the mutant's build, so the cap is not a constant.
    @Test
    void aDerivedBound_isThreeTimesTheControlsMavenTime() throws Exception {
        var out = batch(withKey(modules(null), "mvnSecs", 100), mutation("mA", "A", "ATest", "MUT"));
        var bounds = Files.readAllLines(home.resolve("bounds.log")).stream().map(line -> line.split(" ")[0]).toList();

        assertThat(out.log()).contains("control maven 100s; per-mutant bound 300s");
        assertThat(bounds).hasSize(builds().size()).last().isEqualTo("300");
    }

    /// Every build carries its bound to bb-build (#116): a mutant's own, the control's --timeout; and the run's one submit time.
    @Test
    void everyBuild_carriesItsBound_andTheRunsSubmitTime() throws Exception {
        extra = List.of("--timeout", "2");
        buildJson = "{\"mutantTimeoutSecs\":77}";
        batch(modules(null), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));
        var bounds = Files.readAllLines(home.resolve("bounds.log")).stream().map(line -> line.split(" ")).toList();

        assertThat(bounds.stream().map(line -> line[0])).startsWith("120", "77").hasSize(builds().size());
        assertThat(bounds.stream().skip(1).map(line -> line[0])).containsOnly("77");
        assertThat(bounds.stream().map(line -> line[1]).distinct()).singleElement().asString().matches("[0-9]{19}");
    }

    /// A bound is whole seconds (bb-build takes digits): a fractional mutantTimeoutSecs is rounded UP (2.5 -> 3), not down.
    /// Mutation: `int(...)` for `math.ceil(...)` in the bound sent to bb-build -> 2 here, red (a bound under 1 s is 1 either way: max(1, ...)).
    @Test
    void aFractionalBound_isRoundedUpToAWholeSecond() throws Exception {
        extra = List.of("--timeout", "2");
        buildJson = "{\"mutantTimeoutSecs\":2.5}";
        batch(modules(null), mutation("mA", "A", "ATest", "MUT"));
        var bounds = Files.readAllLines(home.resolve("bounds.log")).stream().map(line -> line.split(" ")[0]).toList();

        assertThat(bounds).startsWith("120", "3").containsOnly("120", "3");
    }

    /// The control's bound is its --timeout, at least 1 s: --timeout 0 sends 1, not 0. Mutation: `max(0, ...)` for `max(1, ...)` -> 0, red.
    @Test
    void aZeroTimeout_sendsABoundOfOneSecondNotZero() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "0");
        okRcs = List.of(4);
        batch(modules("nostart"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(Files.readAllLines(home.resolve("bounds.log")).stream().map(line -> line.split(" ")[0]).toList()).first().isEqualTo("1");
    }

    /// The queue wait expires for a batch that never starts: the run is aborted (exit 4) and every member is NOT-RUN with no build credited.
    @Test
    void aRunAbortedByTheQueueWait_leavesTheRestNotRunCreditedDash() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "0.03");
        okRcs = List.of(4);
        var out = batch(modules("nostart"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.rc()).isEqualTo(4);
        assertThat(out.outcomes()).containsEntry("mA", "NOT-RUN").containsEntry("mC", "NOT-RUN");
        assertThat(out.credited()).containsEntry("mA", "-").containsEntry("mC", "-");
        assertThat(out.md()).startsWith("# bb-mutate results").doesNotContain("ABORTED:");
    }

    /// A lone mutant whose build outlives its bound is TIMEOUT, from a build of one: `solo`.
    @Test
    void aLoneTimeout_isCreditedSolo() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "1");  // a mutated tool that hangs a build ends the row in a minute, not at the default 75
        buildJson = "{\"mutantTimeoutSecs\":1}";
        var out = batch(modules("hang"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "TIMEOUT");
        assertThat(out.credited()).containsEntry("mA", "solo");
        assertThat(out.rc()).isZero();
    }

    /// #162 (v168b u35): a TIMEOUT row adds its note under the end marker, on a paragraph of its own and without trailing spaces (a markdown hard break).
    /// Mutation: the note's `\n\n` -> `  \n` -> the marker line ends in two spaces and no blank line follows, red.
    @Test
    void aTimeoutRow_addsItsNoteInAParagraphOfItsOwn() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "1");
        buildJson = "{\"mutantTimeoutSecs\":1}";
        var out = batch(modules("hang"), mutation("mA", "A", "ATest", "MUT"));

        assertThat(out.md()).contains("; complete; verdicts=1/1\n\nTIMEOUT = mutant exceeded the bound and was killed; counted as DETECTED\n\n| id |");
    }

    /// A batch that outlives its bound is re-run singly: the member that hangs again is TIMEOUT `solo`, the other one is judged solo.
    @Test
    void aTimeoutInABatch_isRerunSinglyAndEachCreditedSolo() throws Exception {
        killableBuilds();
        extra = List.of("--timeout", "1");  // a mutated tool that hangs a build ends the row in a minute, not at the default 75
        buildJson = "{\"mutantTimeoutSecs\":1}";
        var out = batch(modules("hang"), mutation("mA", "A", "ATest", "MUT"), mutation("mC", "C", "CTest", "MUT"));

        assertThat(out.outcomes()).containsEntry("mA", "TIMEOUT").containsEntry("mC", "RED");
        assertThat(out.credited()).containsEntry("mA", "solo").containsEntry("mC", "solo");
        assertThat(builds()).containsExactly("[] false", "[A,C] true", "[A] false", "[C] false");
    }

    /// The TSV carries its columns in the order its rows do (readers take them by position); the md header is pinned apart.
    @Test
    void resultsTsv_headerNamesTheColumnsInRowOrder() throws Exception {
        var out = batch(modules(null), mutation("mA", "A", "ATest", "fine"));

        assertThat(out.tsvHeader()).isEqualTo("id\toutcome\tcredited\texpected_failed\tall_failures\ttestcases\trc\tsecs\tdetail");
    }

    /// `A/src/f.txt` and `./A/src/f.txt` are one file: never batched (a batch would see git name one path where two were applied and
    /// record both APPLY-INVALID); each runs solo.
    @Test
    void aSecondSpellingOfAFile_isNeverBatched() throws Exception {
        var out = batch(modules(null),
                        """
                            {"id":"m1","file":"A/src/f.txt","kind":"lit","old":"ok","new":"fine","expect":["ATest"]}""",
                        """
                            {"id":"m2","file":"./A/src/f.txt","kind":"lit","old":"ko","new":"fine","expect":["BTest"]}""");

        assertThat(out.outcomes()).containsEntry("m1", "SURVIVED").containsEntry("m2", "SURVIVED");
        assertThat(out.credited()).containsEntry("m1", "solo").containsEntry("m2", "solo");
        assertThat(builds()).containsExactly("[] false", "[] false", "[] false");
    }

    /// C/src/f.txt is a tracked symlink to A/src/f.txt: applying the mutant of C changes A's file, git names one other file. Since #167 the preflight finds that
    /// before any build: the aliased mutant is APPLY-INVALID, its valid neighbour NOT-RUN, the batch refused (it used to be re-run singly after a control).
    /// The tree is left clean, A's file restored.
    @Test
    void anAliasedMutant_isFoundByThePreflight_andTheTreeStaysClean() throws Exception {
        sh("""
           set -e
           cd "%s" && rm C/src/f.txt && ln -s ../../A/src/f.txt C/src/f.txt
           git add -A && git -c user.name=t -c user.email=t@t commit -qm link
           git push -q origin HEAD:refs/heads/main && git fetch -q origin
           """.formatted(co));
        okRcs = List.of(2);
        var out = batch(modules(null),
                        mutation("mA", "A", "ATest", "fine"),
                        """
                            {"id":"mC","file":"C/src/f.txt","kind":"lit","old":"ko","new":"fine","expect":["CTest"]}""");

        assertThat(out.outcomes()).containsEntry("mC", "APPLY-INVALID").containsEntry("mA", "NOT-RUN");
        assertThat(out.detail("mC")).startsWith("git diff touched ['A/src/f.txt'] expected ['C/src/f.txt']");
        assertThat(line5(out.md())).as("the diff guard's refusal is an `apply` one (v168b u29)").contains("mC (apply: git diff touched").doesNotContain("(compile:");
        assertThat(home.resolve("builds.log")).doesNotExist();
        assertThat(Files.readString(co.resolve("A/src/f.txt"))).isEqualTo("ok\nko\n");
    }

    /// #112: bb-mutate adds `-pl` from the spec and `-am` only through `extra`. This row runs the REAL bb-build: B depends on A, A is not installed in
    /// `.m2-local`, so the first build, the compile preflight `-pl B test-compile` (#167; it was the control's `-pl B test` before), is refused at submit (rc 11) and bb-mutate stops there, the refusal in the detail, no mutant launched.
    @Test
    void aBuildWithoutAm_withASiblingNotInstalled_stopsAtTheControl_withBbBuildsRefusal() throws Exception {
        assumeTrue(BbFixtures.linux(), "bb-build needs GNU tools, flock and pgrep");
        var tools = home.resolve("tools");

        BbFixtures.executable(tools.resolve("bb-build"),
                              Files.readString(BbFixtures.OPS_BB.resolve("bb-build")));
        for (var f : List.of("bb-queue-lib.sh", "bb-portgroup.py", "bb-modules.py")) {
            Files.copy(BbFixtures.OPS_BB.resolve(f), tools.resolve(f), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }

        BbFixtures.executable(tools.resolve("bb-cp-record"), "#!/bin/sh\nexit 0\n");
        BbFixtures.executable(tools.resolve("bb-netns-run"), "#!/bin/sh\nexit 0\n");
        var ns = "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>";
        var parent = "<parent><groupId>g.x</groupId><artifactId>root</artifactId><version>1</version></parent>";

        Files.writeString(co.resolve("pom.xml"),
                          ns
                         + "<groupId>g.x</groupId><artifactId>root</artifactId><version>1</version><packaging>pom</packaging>"
                         + "<modules><module>A</module><module>B</module><module>C</module></modules></project>\n");
        Files.writeString(co.resolve("A/pom.xml"), ns + parent + "<artifactId>A</artifactId></project>\n");
        Files.writeString(co.resolve("C/pom.xml"), ns + parent + "<artifactId>C</artifactId></project>\n");
        Files.writeString(co.resolve("B/pom.xml"),
                          ns + parent
                         + "<artifactId>B</artifactId><dependencies><dependency><groupId>g.x</groupId><artifactId>A</artifactId>"
                         + "</dependency></dependencies></project>\n");
        sh("""
           set -e
           cd "%s"
           git add -A && git -c user.name=t -c user.email=t@t commit -qm poms
           git push -q origin HEAD:refs/heads/main && git fetch -q origin
           """.formatted(co));
        buildJson = "{\"pl\":\"B\"}";
        okRcs = List.of(2);
        buildEnv = new HashMap<>(Map.of("BB_TEST_QUEUE_ROOT",
                                        dir.resolve("q").toString(),
                                        "BB_TEST_PRIORITIES",
                                        dir.resolve("none-priorities").toString(),
                                        "BB_TEST_PORT_MODULES",
                                        dir.resolve("none-modules").toString(),
                                        "BB_PORT_GROUP",
                                        "0"));
        var out = batch(modules(null), mutation("mB", "B", "BTest", "MUT"));

        assertThat(out.rc()).isEqualTo(2);
        assertThat(out.md()).contains("ABORTED: compile preflight CALL-REFUSED on mB")
                  .contains("bb-build exit 11")
                  .contains("A=g.x:A:1")
                  .contains("add -am, or install them first");
        assertThat(out.log()).contains("[mB.compile] bb-build").doesNotContain("[control] bb-build").doesNotContain("[mB] bb-build");
        assertThat(out.outcomes()).as("the mutant was never launched").containsEntry("mB", "NOT-RUN");
        assertThat(home.resolve("builds.log")).as("no build ran").doesNotExist();
        assertThat(dir.resolve("q/waiting")).as("nothing queued").isEmptyDirectory();
    }

    // ---- #135: no exit before the first flush is silent

    private static final String RAW_SPEC = "spec-raw.json";

    private record Raw(int rc, String stderr, String md, String log) {
        String firstLine() {
            return md.lines().findFirst().orElse("<empty>");
        }
    }

    /// bb-mutate on the fixture checkout with `spec` as the spec file (null: no such file) and the given extra arguments; never asserts the rc.
    private Raw raw(String spec, String... extraArgs) throws Exception {
        return rawIn(co, spec, extraArgs);
    }

    private Raw rawIn(Path checkout, String spec, String... extraArgs) throws Exception {
        var specPath = dir.resolve(RAW_SPEC);
        var out = dir.resolve("out-raw");
        var argv = new java.util.ArrayList<>(List.of("python3", TOOL.toString(), checkout.toString(), specPath.toString(), out.toString()));

        argv.addAll(List.of(extraArgs));
        if (spec != null) {
            Files.writeString(specPath, spec);
        }
        var run = BbFixtures.run(argv, Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(), "BB_OWNER", "t"), null, null);

        return new Raw(run.rc(), run.stderr(), read(out.resolve("results.md")), read(out.resolve("bb-mutate.log")));
    }

    private static String read(Path p) throws IOException {
        return Files.exists(p) ? Files.readString(p) : "";
    }

    /// INVARIANT (#135): an exit before the first flush is non-zero and results.md starts `ABORTED: <reason>`; nothing was built.
    private void assertAborted(Raw run, int rc, String firstLine) throws IOException {
        assertThat(run.rc()).as(run.stderr()).isEqualTo(rc);
        assertThat(run.firstLine()).as(run.md()).startsWith(firstLine);
        assertThat(home.resolve("builds.log")).doesNotExist();
    }

    /// The incident (bigboy v130b, 03:00:35): a spec file that is not there wrote one log line and died with a traceback on stderr, no results.md.
    /// Mutation: `spec_load` back to a bare `json.load(open(spec_p))` -> no results.md, red.
    @Test
    void aMissingSpec_leavesAbortedResults_exitTwo() throws Exception {
        var run = raw(null);

        assertAborted(run, 2, "ABORTED: spec not found: " + dir.resolve(RAW_SPEC));
        assertThat(run.log()).contains("FATAL spec not found");
    }

    @Test
    void aSpecThatIsNotJson_leavesAbortedResults() throws Exception {
        assertAborted(raw("this is not json"), 2, "ABORTED: spec is not valid JSON: " + dir.resolve(RAW_SPEC));
    }

    @Test
    void aSpecWithoutMutations_leavesAbortedResults() throws Exception {
        assertAborted(raw("{\"build\":{}}"), 2, "ABORTED: spec has no \"mutations\": " + dir.resolve(RAW_SPEC));
    }

    @Test
    void aSpecWithAnEntryThatIsNotAnObject_leavesAbortedResults() throws Exception {
        assertAborted(raw("{\"build\":{},\"mutations\":[\"mA\"]}"), 2, "ABORTED: spec \"mutations\" holds an entry that is not a JSON object");
    }

    @Test
    void duplicateIds_leaveAbortedResults() throws Exception {
        assertAborted(raw("{\"build\":{},\"mutations\":[" + mutation("mA", "A", "ATest", "MUT") + "," + mutation("mA", "C", "CTest", "MUT") + "]}"),
                      2,
                      "ABORTED: duplicate mutation ids");
    }

    /// An exception no die() foresaw (build.mutantTimeoutSecs is not a number): the traceback stays on stderr, results.md says so too, exit 1.
    /// Mutation: drop the top-level `except BaseException` -> no results.md, red.
    @Test
    void anUnforeseenException_leavesAbortedResults_withTheTraceback() throws Exception {
        var run = raw("{\"build\":{\"mutantTimeoutSecs\":\"abc\"},\"mutations\":[" + mutation("mA", "A", "ATest", "MUT") + "]}");

        assertAborted(run, 1, "ABORTED: uncaught ValueError");
        assertThat(run.stderr()).contains("Traceback");
        assertThat(run.log()).contains("FATAL uncaught ValueError");
    }

    @Test
    void aTimeoutThatIsNotANumber_leavesAbortedResults() throws Exception {
        assertAborted(raw("{\"build\":{},\"mutations\":[]}", "--timeout", "soon"), 2, "ABORTED: --timeout takes a number of minutes");
    }

    /// Every exit site of spec_load() and of the argument loop that writes ABORTED, one row each (v135b: reachable, were unpinned).
    /// Mutation: `except OSError` branch of spec_load removed -> an uncaught IsADirectoryError (first line `ABORTED: uncaught`), red.
    @Test
    void aSpecThatCannotBeRead_leavesAbortedResults() throws Exception {
        Files.createDirectories(dir.resolve(RAW_SPEC));

        assertAborted(raw(null), 2, "ABORTED: spec unreadable: " + dir.resolve(RAW_SPEC));
    }

    /// Mutation: drop the `isinstance(spec, dict)` check -> `[1]` fails in `key not in spec` as a TypeError-free `"build" missing`, wrong first line, red.
    @Test
    void aSpecThatIsNotAJsonObject_leavesAbortedResults() throws Exception {
        assertAborted(raw("[1]"), 2, "ABORTED: spec is not a JSON object: " + dir.resolve(RAW_SPEC));
    }

    /// Mutation: drop the kind check of the loop, or swap its two kinds -> the wrong or no line, red.
    @Test
    void aSpecKeyOfTheWrongType_leavesAbortedResults_namingTheTypeItNeeds() throws Exception {
        assertAborted(raw("{\"build\":[],\"mutations\":[]}"), 2, "ABORTED: spec \"build\" is not a JSON object: " + dir.resolve(RAW_SPEC));
        assertAborted(raw("{\"build\":{},\"mutations\":{}}"), 2, "ABORTED: spec \"mutations\" is not a JSON array: " + dir.resolve(RAW_SPEC));
    }

    /// `--timeout` as the last argument raises IndexError in the argument loop, not ValueError.
    /// Mutation: `except (IndexError, ValueError)` back to `except ValueError` -> an uncaught IndexError (rc 1, `ABORTED: uncaught`), red.
    @Test
    void aTimeoutFlagWithoutAValue_leavesAbortedResults() throws Exception {
        assertAborted(raw("{\"build\":{},\"mutations\":[]}", "--timeout"), 2, "ABORTED: --timeout takes a number of minutes");
    }

    /// The usage exit comes before the out dir exists (OUT is None): exit 2 and the usage text, no traceback, nothing created. A bare
    /// `sys.exit(2)` reaches the top-level handler, whose `not OUT` guard must let it pass.
    /// Mutation: drop `not OUT` from abort_results -> a TypeError from os.path.join(None, ...) out of the handler (rc 1, Traceback), red.
    @Test
    void aWrongNumberOfArguments_isUsageExitTwo_withNoOutDirAndNoTraceback() throws Exception {
        var out = dir.resolve("out-raw");
        var run = BbFixtures.run(List.of("python3", TOOL.toString(), co.toString(), dir.resolve(RAW_SPEC).toString()),
                                 Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(), "BB_OWNER", "t"),
                                 null,
                                 null);

        assertThat(run.rc()).as(run.stderr()).isEqualTo(2);
        assertThat(run.stderr()).contains("bb-mutate <checkout-dir> <spec.json> <out-dir>").doesNotContain("Traceback");
        assertThat(out).doesNotExist();
    }

    /// A reason with a newline keeps its first line in the `ABORTED:` line and the rest in a fenced block (a spec path may hold a newline).
    /// Mutation: abort_results writes the whole reason on the first line, or drops the fence -> red.
    @Test
    void aReasonOfSeveralLines_putsTheRestInAFencedBlock() throws Exception {
        var specPath = dir.resolve("spec\nraw.json");
        var out = dir.resolve("out-raw");
        var run = BbFixtures.run(List.of("python3", TOOL.toString(), co.toString(), specPath.toString(), out.toString()),
                                 Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(), "BB_OWNER", "t"),
                                 null,
                                 null);
        var md = read(out.resolve("results.md"));

        assertThat(run.rc()).as(run.stderr()).isEqualTo(2);
        assertThat(md.lines().findFirst().orElse("")).isEqualTo("ABORTED: spec not found: " + dir.resolve("spec"));
        assertThat(md).contains("\n```\nraw.json\n```\n");
    }

    /// The preflight die(), the real incident's other face (a checkout whose maven.config is not its own): results.md names it, and a results.md that an
    /// earlier run left in the same out dir is replaced, never left to read as this run's.
    /// Mutation: drop `abort_results` from die() -> the stale file stays, red.
    @Test
    void aPreflightRefusal_leavesAbortedResults_andReplacesAStaleOne() throws Exception {
        var stale = Files.createDirectories(dir.resolve("out-raw")).resolve("results.md");

        Files.writeString(stale, "# bb-mutate results\n\nSHA stale\n");
        Files.writeString(co.resolve(".mvn/maven.config"), "-Dmaven.repo.local=/elsewhere/.m2-local\n");
        var run = raw("{\"build\":{},\"mutations\":[" + mutation("mA", "A", "ATest", "MUT") + "]}");

        assertAborted(run, 2, "ABORTED: maven.config does not carry this checkout's own .m2-local: not a bb-checkout");
        assertThat(run.md()).doesNotContain("SHA stale");
    }

    /// A driver killed (SIGTERM) while its control build waits has flushed nothing: results.md says it was terminated, and it still dies of the signal.
    /// Mutation: drop the SIGTERM handler -> no results.md, red.
    @Test
    void aDriverTerminatedBeforeItsFirstFlush_leavesAbortedResults() throws Exception {
        BbFixtures.executable(home.resolve("tools/bb-build"), "#!/bin/sh\necho ticket=T1\n");  // queued, never started, never ends
        Files.writeString(dir.resolve(RAW_SPEC), "{\"build\":{},\"mutations\":[" + mutation("mA", "A", "ATest", "MUT") + "]}");
        var out = dir.resolve("out-raw");
        var proc = BbFixtures.process(List.of("python3", TOOL.toString(), co.toString(), dir.resolve(RAW_SPEC).toString(), out.toString()),
                                      Map.of("PATH", System.getenv("PATH"), "HOME", home.toString(), "BB_OWNER", "t"))
                             .redirectErrorStream(true)
                             .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                             .start();
        var deadline = System.nanoTime() + 60_000_000_000L;

        while (!read(out.resolve("bb-mutate.log")).contains("bb-build exit=0") && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(read(out.resolve("bb-mutate.log"))).contains("bb-build exit=0");
        proc.destroy();
        assertThat(proc.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        assertThat(proc.exitValue()).isEqualTo(143);
        assertThat(read(out.resolve("results.md")).lines().findFirst().orElse("")).isEqualTo("ABORTED: terminated by SIGTERM");
    }

    // ---- harness
    private String specName = "spec.json";
    private String buildJson = "{}";
    private List<String> extra = List.of();
    private List<Integer> okRcs = List.of(0, 5);
    private Map<String, String> buildEnv = Map.of();

    private record Result(int rc,
                          Map<String, String> outcomes,
                          Map<String, String> credited,
                          String stdout,
                          String stderr,
                          String log,
                          String md,
                          String tsvHeader,
                          List<String> tsvRows) {
        String tsvRow(String id) {
            return tsvRows.stream()
                          .filter(r -> r.startsWith(id + "\t"))
                          .findFirst()
                          .orElseThrow();
        }

        /// the all_failures column of a mutant's TSV row
        String allFailures(String id) {
            return tsvRow(id).split("\t", -1) [4];
        }

        /// the detail column of a mutant's TSV row (empty when the column is absent)
        String detail(String id) {
            var cols = tsvRow(id).split("\t", -1);

            return cols[cols.length - 1];
        }
    }

    /// scenario with one more top-level key, put right after the opening brace (so keys stack)
    private static String withKey(String scenario, String key, int value) {
        assertThat(scenario).startsWith("{");

        return "{\"" + key + "\":" + value + "," + scenario.substring(1);
    }

    /// A and C take the given faults when mutated; `key` = 2 on the scenario, so a build of both mutated reads the key
    private static String inertModules(String key, String a, String c) {
        return withKey("""
                       {"modules":[{"name":"A","class":"ATest","cases":["t1","t2"],"fault":"%s"},
                                    {"name":"B","deps":["A"],"class":"BTest","cases":["t1"]},
                                    {"name":"C","class":"CTest","cases":["t1"],"fault":"%s"}]}""".formatted(a, c),
                       key,
                       2);
    }

    /// The builds that bb-mutate must kill (a bound or the queue wait): its kill path lists /proc and calls `~/tools/bb-queue reap`.
    private void killableBuilds() throws IOException {
        assumeTrue(Files.isDirectory(Path.of("/proc")),
                   "the kill path of bb-mutate reads /proc");
        BbFixtures.executable(home.resolve("tools/bb-queue"), "#!/bin/sh\nexit 0\n");
    }

    private static String mutation(String id, String module, String test, String to) {
        return """
            {"id":"%s","file":"%s/src/f.txt","kind":"lit","old":"ok","new":"%s","expect":["%s"]}""".formatted(id,
                                                                                                              module,
                                                                                                              to,
                                                                                                              test);
    }

    /// reactor order A, B (depends on A), C; `fault` applies to module A only (null: none)
    private static String modules(String fault) {
        var fa = fault == null
                 ? "null"
                 : "\"" + fault + "\"";

        return """
            {"modules":[{"name":"A","class":"ATest","cases":["t1","t2"],"fault":%s},
                         {"name":"B","deps":["A"],"class":"BTest","cases":["t1"]},
                         {"name":"C","class":"CTest","cases":["t1"]}]}""".formatted(fa);
    }

    private Result batch(String scenario, String... mutations) throws Exception {
        return batchWith(null, scenario, mutations);
    }

    /// bb-mutate --batch of `script` over the fixture checkout and `out`, the fake bb-build running `scenario`; never asserts the rc.
    private BbFixtures.Outcome runBatch(Path script, String scenario, String... mutations) throws Exception {
        var out = dir.resolve("out");

        Files.writeString(home.resolve("scenario.json"), scenario);
        Files.writeString(dir.resolve(specName),
                          "{\"build\":" + buildJson + ",\"mutations\":[" + String.join(",", mutations) + "]}");
        var env = new HashMap<String, String>();

        env.put("PATH", System.getenv("PATH"));
        env.put("HOME", home.toString());
        env.put("BB_OWNER", "t");
        env.putAll(buildEnv);
        var argv = new java.util.ArrayList<>(List.of("python3",
                                                     script.toString(),
                                                     co.toString(),
                                                     dir.resolve(specName).toString(),
                                                     out.toString(),
                                                     "--batch"));

        argv.addAll(extra);

        return BbFixtures.run(argv, env, null, null);
    }

    private Result batchWith(String tool, String scenario, String... mutations) throws Exception {
        var script = tool == null
                     ? TOOL
                     : Files.writeString(dir.resolve("old-bb-mutate"), tool);
        var out = dir.resolve("out");
        var run = runBatch(script, scenario, mutations);

        assertThat(run.rc()).as(run.stdout() + run.stderr()).isIn(okRcs);
        var outcomes = new HashMap<String, String>();
        var credited = new HashMap<String, String>();

        Files.readAllLines(out.resolve("results.tsv"))
             .stream()
             .skip(1)
             .map(l -> l.split("\t"))
             .forEach(c -> {
                 outcomes.put(c[0], c[1]);
                 credited.put(c[0], c[2]);
             });

        return new Result(run.rc(),
                          outcomes,
                          credited,
                          run.stdout(),
                          run.stderr(),
                          Files.readString(out.resolve("bb-mutate.log")),
                          Files.readString(out.resolve("results.md")),
                          Files.readAllLines(out.resolve("results.tsv")).get(0),
                          Files.readAllLines(out.resolve("results.tsv")).stream().skip(1).toList());
    }

    /// one `[mutated modules] fae` line per build the fake bb-build ran
    private List<String> builds() throws IOException {
        return Files.readAllLines(home.resolve("builds.log"));
    }

    /// one `[mutated modules] args cp=<BB_NO_CP_RECORD>` line per compile preflight the fake bb-build ran (#167)
    private List<String> compiles() throws IOException {
        return Files.readAllLines(home.resolve("compile.log"));
    }

    /// results.md line 5: the verdict / end marker
    private static String line5(String md) {
        return md.lines().skip(4).findFirst().orElse("<no line 5>");
    }

    /// the content of a git object of the checkout
    private String gitShow(Path repo, String spec) throws Exception {
        var run = BbFixtures.run(List.of("git", "-C", repo.toString(), "show", spec), Map.of("PATH", System.getenv("PATH"), "HOME", dir.toString()), null, null);

        assertThat(run.rc()).as(run.stderr()).isZero();

        return run.stdout();
    }

    private void sh(String script) throws Exception {
        var env = new HashMap<String, String>();

        env.put("PATH", System.getenv("PATH"));
        env.put("HOME", dir.toString());
        var run = BbFixtures.run(List.of("bash", "-c", script), env, null, null);

        assertThat(run.rc()).as(run.stderr()).isZero();
    }

    private static boolean has(String tool) {
        try {
            return BbFixtures.run(List.of(tool, "--version"),
                                  new HashMap<>(Map.of("PATH",
                                                       System.getenv("PATH"))),
                                  null,
                                  null)
                             .rc() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = BbMutateIT.class.getResourceAsStream("/bb/" + name)) {
            assertThat(in).as("test resource bb/" + name).isNotNull();

            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}

package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Map;

import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.mutate.adapter.LogNotes;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.ControlRed;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.Finished;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.pragmatica.temper.v2.agent.mutate.MutateDriverFixtures.mutant;

/// The driver's sequence (MU1, MU4-MU6, C-S6-SPLIT G6) over fake seams: what it applies, builds, restores and seals, in order.
class MutateDriverTest {
    private final MutateDriverFixtures world = new MutateDriverFixtures();

    private MutateJob job(String pl, String... ids) {
        return MutateJob.mutateJob(List.of(ids).stream().map(MutateDriverFixtures::mutant).toList(), List.of("mvn", "verify"), pl).unwrap();
    }

    @Test
    void aRedControl_buildsNothingElse_sealsNoRow_andEndsControlRed() {
        world.ends.put("control", MutateDriverFixtures.red());

        var end = world.driver().run(job("", "m1", "m2")).unwrap();

        assertThat(end).isInstanceOf(ControlRed.class);
        assertThat(world.log).containsExactly("build control");
        assertThat(world.sealed()).isEmpty();
    }

    @Test
    void controlRed_hasItsOwnCode_distinctFromEveryOtherEnding() {
        var code = ControlRed.controlRed().exitCode();

        assertThat(code).isEqualTo(ExitCodes.exitCode(WaitOutcome.CONTROL_RED));
        assertThat(code).isNotIn(ExitCodes.exitCode(WaitOutcome.OK),
                                 ExitCodes.exitCode(WaitOutcome.FAILED),
                                 ExitCodes.exitCode(WaitOutcome.INCOMPLETE),
                                 ExitCodes.exitCode(WaitOutcome.LOST),
                                 ExitCodes.USAGE);
    }

    @Test
    void mutantsRunOneAtATime_eachRestoredBeforeTheNextIsApplied() {
        world.ends.put("m1", MutateDriverFixtures.killed());

        world.driver().run(job("", "m1", "m2")).unwrap();

        assertThat(world.log).containsExactly("build control",
                                              "apply m1", "build m1", "restore src/m1.java", "row m1 RED",
                                              "apply m2", "build m2", "restore src/m2.java", "row m2 SURVIVED");
    }

    @Test
    void everyMutantGetsExactlyOneRow() {
        world.driver().run(job("", "m1", "m2", "m3")).unwrap();

        assertThat(world.sealed()).extracting(row -> row.id()).containsExactly("m1", "m2", "m3");
    }

    /// #539: a killed mutant's row names its own run's failing tests; a survivor and a no-verdict row carry none.
    @Test
    void aKilledRowCarriesItsOwnFailures_andASurvivorAndANoVerdictRowCarryNone() {
        world.ends.put("m1", MutateDriverFixtures.killed());

        var end = (Finished) world.driver().run(job("", "m1", "m2")).unwrap();

        assertThat(end.rows()).extracting(row -> row.id(), row -> row.killers())
                              .containsExactly(tuple("m1", List.of("org.x.ATest#t")),
                                               tuple("m2", List.of()));
    }

    /// The expected test is last in the alphabet and six others failed with it: it leads the row and survives the cut.
    @Test
    void aKilledRowNamesTheExpectedFailureFirst_whenMoreTestsFailedThanARowHolds() {
        var failures = List.of("a.BTest#t1", "a.BTest#t2", "a.BTest#t3", "a.BTest#t4", "a.BTest#t5", "a.BTest#t6", "org.x.ATest#t");

        world.ends.put("m1", BuildEnd.buildEnd(OwnRun.ownRun(1, Map.of("org.x.ATest", 3), failures, false), false, 2_000_000L, 1_000L));

        var end = (Finished) world.driver().run(job("", "m1")).unwrap();

        assertThat(end.rows()).singleElement()
                              .satisfies(row -> assertThat(row.killers())
                                      .containsExactly("org.x.ATest#t", "a.BTest#t1", "a.BTest#t2", "a.BTest#t3", "a.BTest#t4"));
    }

    @Test
    void theRestoreRunsWhenTheBuildCannotStart_andTheRowCarriesNoVerdict() {
        world.failBuilding = true;

        var end = (Finished) world.driver().run(job("", "m1")).unwrap();

        assertThat(world.log).containsSubsequence("apply m1", "build m1", "restore src/m1.java");
        assertThat(end.rows()).singleElement().satisfies(row -> assertThat(row.outcome().carriesVerdict()).isFalse());
    }

    @Test
    void aFailedRestoreAbortsTheTicket_andNoLaterMutantIsApplied() {
        world.failRestore = true;

        var end = world.driver().run(job("", "m1", "m2"));

        assertThat(end.isFailure()).isTrue();
        assertThat(world.log).doesNotContain("apply m2");
        assertThat(world.sealed()).isEmpty();
    }

    @Test
    void aDefinitionThatDoesNotApply_isApplyInvalid_andNothingIsBuilt() {
        world.failApply = true;

        var end = (Finished) world.driver().run(job("", "m1")).unwrap();

        assertThat(world.log).doesNotContain("build m1");
        assertThat(world.sealed()).singleElement().extracting(row -> row.outcome().text()).isEqualTo("APPLY-INVALID");
        assertThat(end.exitCode()).isEqualTo(ExitCodes.exitCode(WaitOutcome.INCOMPLETE));
    }

    @Test
    void everyRowWithAVerdict_endsExitZero_aSurvivorIncluded() {
        var end = (Finished) world.driver().run(job("", "m1")).unwrap();

        assertThat(end.rows()).singleElement().extracting(row -> row.outcome().text()).isEqualTo("SURVIVED");
        assertThat(end.exitCode()).isZero();
    }

    @Test
    void mutantBuildsAreBoundedByTheControl_theControlIsNot() {
        world.driver().run(job("", "m1")).unwrap();

        assertThat(world.builtWithBound).containsExactly("m1");
    }

    @Test
    void aMultiModuleSpecRunsItsMutantBuildsWithFailureIgnore_notItsControl() {
        world.driver().run(job("a,b", "m1")).unwrap();

        assertThat(world.argvOf.get("control")).doesNotContain(MutateArgs.FAILURE_IGNORE);
        assertThat(world.argvOf.get("m1")).contains(MutateArgs.FAILURE_IGNORE);
    }

    @Test
    void aJobWithNoMutants_isRefused() {
        assertThat(MutateJob.mutateJob(List.of(), List.of("mvn"), "").isFailure()).isTrue();
    }

    @Test
    void aJobWithTheSameIdTwice_isRefused() {
        assertThat(MutateJob.mutateJob(List.of(mutant("m1"), mutant("m1")), List.of("mvn"), "").isFailure()).isTrue();
    }

    @Test
    void aJobWithAnIdThatIsNotAPlainName_isRefusedBeforeAnythingIsEdited() {
        assertThat(MutateJob.mutateJob(List.of(mutant("a/b")), List.of("mvn"), "").isFailure()).isTrue();
        assertThat(MutateJob.mutateJob(List.of(mutant("..")), List.of("mvn"), "").isFailure()).isTrue();
        assertThat(MutateJob.mutateJob(List.of(mutant("")), List.of("mvn"), "").isFailure()).isTrue();
    }

    private MutateJob spelledJob() {
        return MutateJob.mutateJob(List.of(MutateDriverFixtures.spelledMutant("m1")), List.of("mvn", "verify"), "").unwrap();
    }

    @Test
    void aNearMissKillIsNamedInMutateLogWithBothSpellings(@TempDir Path dir) throws Exception {
        var log = dir.resolve("mutate.log");

        Files.writeString(log, "the mutant's own output\n");
        world.ends.put("m1", MutateDriverFixtures.nearMiss());

        world.driver(LogNotes.logNotes(log)).run(spelledJob()).unwrap();

        assertThat(Files.readString(log)).isEqualTo("the mutant's own output\n"
                                                    + "mutant m1 KILLED-ELSEWHERE: expected ATest#t(Path); failed org.x.ATest#t(String)\n");
    }

    @Test
    void aKillThatIsNoNearMissAddsNoLine() {
        world.ends.put("m1", MutateDriverFixtures.killed());

        world.driver().run(job("", "m1")).unwrap();

        assertThat(world.log).noneMatch(line -> line.startsWith("note "));
    }

    @Test
    void aNoteThatCannotBeWrittenLeavesTheRowSealed() {
        world.ends.put("m1", MutateDriverFixtures.nearMiss());
        world.failNote = true;

        var end = world.driver().run(spelledJob()).unwrap();

        assertThat(end).isInstanceOf(Finished.class);
        assertThat(world.log).contains("row m1 KILLED-ELSEWHERE");
    }
}

package org.pragmatica.temper.v2.agent.mutate;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.mutate.Edits.Original;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.Fatal;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.ControlRed;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.Finished;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// The mutate driver (MU1): the control first, then each mutant in order, one at a time. A red control ends the run before any mutant
/// is built (G6); each other mutant is applied, built in its own sub-cgroup, restored (on every path out of the build), classified
/// and sealed as one row. A restore that fails ends the run as a failure: the workspace is not trustworthy for the next mutant (MU6).
public record MutateDriver(Edits edits, MutantBuild builds, RowSink rows, Notes notes) {
    private static final String CONTROL = "control";

    public MutateDriver(Edits edits, MutantBuild builds, RowSink rows, Notes notes) {
        this.edits = edits;
        this.builds = builds;
        this.rows = rows;
        this.notes = notes;
        Components.nonNull(this);
    }

    public static MutateDriver mutateDriver(Edits edits, MutantBuild builds, RowSink rows, Notes notes) {
        return new MutateDriver(edits, builds, rows, notes);
    }

    public Result<MutateEnd> run(MutateJob job) {
        return builds.build(CONTROL,
                            job.argv(),
                            Option.none())
                     .fold(cause -> cause instanceof Fatal fatal
                                    ? nothingRan(job, fatal)
                                    : cause.result(),
                           end -> afterControl(job, end));
    }

    /// The control itself ended in an `Error` (#622): the log says so and every mutant reads `NOT-RUN`.
    private Result<MutateEnd> nothingRan(MutateJob job, Fatal fatal) {
        stopped(CONTROL, fatal);

        return Result.allOf(job.definitions().stream().map(definition -> notRun(definition).map(Step::row))).map(Finished::finished);
    }

    private Result<Step> notRun(MutantDef definition) {
        var row = MutantRow.mutantRow(definition.id(), MutantOutcome.NOT_RUN);

        return rows.seal(row)
                   .map(_ -> Step.step(row, true));
    }

    /// FER (degrade forward): a line that cannot be written is dropped; the rows still say `NOT-RUN`.
    private Result<Unit> stopped(String at, Fatal fatal) {
        return notes.note("mutate stopped at " + at
                         + ": " + fatal.message()
                         + "; it and every mutant after it are NOT-RUN")
                    .recover(_ -> Unit.unit());
    }

    private Result<MutateEnd> afterControl(MutateJob job, BuildEnd control) {
        var verdict = Control.of(control.run(), job.expectAll());

        return switch (verdict) {
            case CONTROL_RED -> sealed(control.run(),
                                       MutantOutcomes.unran(control.run(), job.expectAll()));
            case GREEN -> Bound.bound(control.cpuUsec(), control.wallMillis()).flatMap(bound -> baselineSealed(control.run()).flatMap(_ -> mutants(job,
                                                                                                                                                   verdict,
                                                                                                                                                   bound)));
        };
    }

    /// #481: a green control's counts are the ticket's counts (rule: counts = the baseline pass's counts; mutant passes stay in the per-mutant rows), sealed before the first mutant because the reports
    /// are deleted once read (MU3) and the seal would find none. FER (degrade forward): a seal that fails leaves the record without counts, today's record; verdict, rows and exit code do not depend on it.
    /// Pinned by `GreenControlSealsItsCountsTest`.
    private Result<Unit> baselineSealed(OwnRun control) {
        return rows.control(control,
                            List.of())
                   .recover(_ -> Unit.unit());
    }

    /// #497: the red control's evidence is sealed before the exit-16 end. FER (degrade forward): a seal that fails leaves the record without counts and failing tests, today's record; the verdict, the exit code and the empty rows are the same, so the failure is not worth a `LOST` (`ControlRedSealsItsEvidenceTest` pins an unreadable file; the failed write is the same record).
    private Result<MutateEnd> sealed(OwnRun control, List<String> unran) {
        return rows.control(control, unran)
                   .recover(_ -> Unit.unit())
                   .map(_ -> ControlRed.controlRed());
    }

    /// After an `Error` (`Step.stopped`) nothing more is applied or built: each later mutant is sealed `NOT-RUN`.
    private Result<MutateEnd> mutants(MutateJob job, Control control, Bound bound) {
        return job.definitions()
                  .stream()
                  .reduce(Result.success(List.<Step> of()),
                          (done, definition) -> done.flatMap(steps -> next(job, control, bound, definition, steps).map(step -> with(steps,
                                                                                                                                    step))),
                          (first, _) -> first)
                  .map(steps -> Finished.finished(steps.stream().map(Step::row).toList()));
    }

    private Result<Step> next(MutateJob job, Control control, Bound bound, MutantDef definition, List<Step> done) {
        return done.stream()
                   .anyMatch(Step::stopped)
               ? notRun(definition)
               : one(job, control, bound, definition);
    }

    private static List<Step> with(List<Step> steps, Step step) {
        var all = new ArrayList<>(steps);

        all.add(step);

        return all;
    }

    /// FER (degrade forward): a definition that does not apply becomes an `APPLY-INVALID` row, which carries no verdict, so the run
    /// ends `INCOMPLETE` and names it; nothing was edited, so nothing needs restoring. Pinned by
    /// `aDefinitionThatDoesNotApply_isApplyInvalid_andNothingIsBuilt`.
    private Result<Step> one(MutateJob job, Control control, Bound bound, MutantDef definition) {
        return edits.apply(definition)
                    .fold(_ -> sealed(control,
                                      MutantRow.mutantRow(definition.id(),
                                                          MutantOutcome.APPLY_INVALID)).map(row -> Step.step(row, false)),
                          original -> built(job, control, bound, definition, original));
    }

    /// The build is made before the restore and its result is read after it, so the restore runs whether the build ended or could not
    /// start. FER: a build that could not start is a `NOT-RUN` row (no verdict), pinned by
    /// `theRestoreRunsWhenTheBuildCannotStart_andTheRowCarriesNoVerdict`.
    private Result<Step> built(MutateJob job, Control control, Bound bound, MutantDef definition, Original original) {
        var ended = builds.build(definition.id(), job.mutantArgv(), Option.some(bound));
        var fatal = fatalOf(ended);
        var restored = edits.restore(original);

        fatal.onPresent(cause -> stopped(definition.id(), cause));

        return fatal.fold(() -> restored,
                          _ -> Result.unitResult())
                    .map(_ -> rowOf(definition, bound, ended))
                    .flatMap(row -> sealed(control, row))
                    .flatMap(row -> noted(definition, ended, row))
                    .map(row -> Step.step(row,
                                          fatal.isPresent()));
    }

    private static Option<Fatal> fatalOf(Result<BuildEnd> ended) {
        return ended.fold(cause -> cause instanceof Fatal fatal
                                   ? Option.some(fatal)
                                   : Option.none(),
                          _ -> Option.none());
    }

    /// FER (degrade forward): a `KILLED-ELSEWHERE` row whose failure is in the class of a method-level `expect` entry but not in its
    /// method gets one line in the build log naming both spellings (#449); the row is already sealed, so a line that cannot be
    /// written is dropped and the row stands. Pinned by `aNoteThatCannotBeWrittenLeavesTheRowSealed`.
    private Result<MutantRow> noted(MutantDef definition, Result<BuildEnd> ended, MutantRow row) {
        return nearMiss(definition, ended, row).fold(() -> Result.success(row),
                                                     line -> notes.note("mutant " + definition.id()
                                                                       + " KILLED-ELSEWHERE: " + line)
                                                                  .fold(_ -> Result.success(row),
                                                                        _ -> Result.success(row)));
    }

    private static Option<String> nearMiss(MutantDef definition, Result<BuildEnd> ended, MutantRow row) {
        return row.outcome() == MutantOutcome.KILLED_ELSEWHERE
               ? ended.fold(_ -> Option.<String> none(),
                            end -> MutantOutcomes.nearMiss(end.run(), definition.expect()))
               : Option.none();
    }

    private static MutantRow rowOf(MutantDef definition, Bound bound, Result<BuildEnd> ended) {
        var outcome = ended.fold(_ -> MutantOutcome.NOT_RUN, end -> classified(definition, bound, end));

        return MutantRow.mutantRow(definition.id(),
                                   outcome,
                                   ended.fold(_ -> List.<String> of(),
                                              end -> MutantOutcomes.killers(end.run(), outcome)),
                                   failure -> MutantOutcomes.expected(failure, definition.expect()));
    }

    private static MutantOutcome classified(MutantDef definition, Bound bound, BuildEnd end) {
        return MutantOutcomes.classify(end.run(),
                                       definition.expect(),
                                       end.oom(),
                                       bound.read(end.cpuUsec(), end.wallMillis()));
    }

    /// The row is sealed only as the control allows (`Control.recordable`): under a red control nothing is recorded.
    private Result<MutantRow> sealed(Control control, MutantRow row) {
        return Result.allOf(control.recordable(List.of(row)).stream().map(rows::seal)).map(_ -> row);
    }

    /// One mutant's sealed row, and whether an `Error` in it ends the building.
    private record Step(MutantRow row, boolean stopped) {
        static Step step(MutantRow row, boolean stopped) {
            return new Step(row, stopped);
        }
    }
}

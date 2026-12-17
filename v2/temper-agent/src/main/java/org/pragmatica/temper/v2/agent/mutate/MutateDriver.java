package org.pragmatica.temper.v2.agent.mutate;

import java.util.ArrayList;
import java.util.List;

import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.mutate.Edits.Original;
import org.pragmatica.temper.v2.agent.mutate.MutantBuild.BuildEnd;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.ControlRed;
import org.pragmatica.temper.v2.agent.mutate.MutateEnd.Finished;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.record.MutantOutcome;
import org.pragmatica.temper.v2.protocol.record.MutateBlock.MutantRow;


/// The mutate driver (MU1): the control first, then each mutant in order, one at a time. A red control ends the run before any mutant
/// is built (G6); each other mutant is applied, built in its own sub-cgroup, restored (on every path out of the build), classified
/// and sealed as one row. A restore that fails ends the run as a failure: the workspace is not trustworthy for the next mutant (MU6).
public record MutateDriver(Edits edits, MutantBuild builds, RowSink rows, Notes notes, BuildLog log) {
    private static final String CONTROL = "control";

    public MutateDriver(Edits edits, MutantBuild builds, RowSink rows, Notes notes, BuildLog log) {
        this.edits = edits;
        this.builds = builds;
        this.rows = rows;
        this.notes = notes;
        this.log = log;
        Components.nonNull(this);
    }

    public static MutateDriver mutateDriver(Edits edits, MutantBuild builds, RowSink rows, Notes notes, BuildLog log) {
        return new MutateDriver(edits, builds, rows, notes, log);
    }

    public Result<MutateEnd> run(MutateJob job) {
        return builds.build(CONTROL,
                            job.argv(),
                            Option.none())
                     .flatMap(end -> afterControl(job, end));
    }

    private Result<MutateEnd> afterControl(MutateJob job, BuildEnd control) {
        var verdict = Control.of(control.run(), job.expectAll(), log);

        return switch (verdict) {
            case Control.Green _ -> Bound.bound(control.cpuUsec(), control.wallMillis()).flatMap(bound -> mutants(job,
                                                                                                                  verdict,
                                                                                                                  bound));
            case Control.NotBuilt _, Control.Compile _, Control.Failures _, Control.Uncredited _ -> red(verdict);
        };
    }

    /// The leg is sealed beside the rows before the run ends; a leg that cannot be sealed fails the run (`LOST`), since the record would otherwise carry a red control with no cause.
    private Result<MutateEnd> red(Control leg) {
        return Result.allOf(leg.cause().stream().map(rows::sealControlCause)).map(_ -> ControlRed.controlRed(leg));
    }

    private Result<MutateEnd> mutants(MutateJob job, Control control, Bound bound) {
        return job.definitions()
                  .stream()
                  .reduce(Result.success(List.<MutantRow> of()),
                          (done, definition) -> done.flatMap(rows -> one(job, control, bound, definition).map(row -> with(rows,
                                                                                                                          row))),
                          (first, _) -> first)
                  .map(Finished::finished);
    }

    private static List<MutantRow> with(List<MutantRow> rows, MutantRow row) {
        var all = new ArrayList<>(rows);

        all.add(row);

        return all;
    }

    /// FER (degrade forward): a definition that does not apply becomes an `APPLY-INVALID` row, which carries no verdict, so the run
    /// ends `INCOMPLETE` and names it; nothing was edited, so nothing needs restoring. Pinned by
    /// `aDefinitionThatDoesNotApply_isApplyInvalid_andNothingIsBuilt`.
    private Result<MutantRow> one(MutateJob job, Control control, Bound bound, MutantDef definition) {
        return edits.apply(definition)
                    .fold(_ -> sealed(control,
                                      MutantRow.mutantRow(definition.id(),
                                                          MutantOutcome.APPLY_INVALID)),
                          original -> built(job, control, bound, definition, original));
    }

    /// The build is made before the restore and its result is read after it, so the restore runs whether the build ended or could not
    /// start. FER: a build that could not start is a `NOT-RUN` row (no verdict), pinned by
    /// `theRestoreRunsWhenTheBuildCannotStart_andTheRowCarriesNoVerdict`.
    private Result<MutantRow> built(MutateJob job,
                                    Control control,
                                    Bound bound,
                                    MutantDef definition,
                                    Original original) {
        var ended = builds.build(definition.id(), job.mutantArgv(), Option.some(bound));

        return edits.restore(original)
                    .map(_ -> rowOf(definition, bound, ended))
                    .flatMap(row -> sealed(control, row))
                    .flatMap(row -> noted(definition, ended, row));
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
        return MutantRow.mutantRow(definition.id(),
                                   ended.fold(_ -> MutantOutcome.NOT_RUN, end -> classified(definition, bound, end)));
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
}

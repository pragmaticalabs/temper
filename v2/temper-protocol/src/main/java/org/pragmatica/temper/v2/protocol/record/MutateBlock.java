package org.pragmatica.temper.v2.protocol.record;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The record's typed `mutate` block (§8): one outcome per mutant id, keyed by it (a second row for one id is refused, so a
/// row cannot be counted twice). It is the only result of a mutate run: there is no status line to parse.
public record MutateBlock(Map<String, MutantOutcome> rows) {
    public MutateBlock(Map<String, MutantOutcome> rows) {
        this.rows = rows;
        Components.nonNull(this);
    }

    private static final Fn1<Cause, String> DUPLICATE_ROW = Causes.forOneValue("Two rows for mutant id %s");

    private static final Fn1<Cause, Spec> NOT_A_MUTATE_SPEC = Causes.forOneValue("Completeness is defined for a mutate spec only: %s");

    public MutateBlock(Map<String, MutantOutcome> rows) {
        rows = Map.copyOf(rows);
        this.rows = rows;
        Components.nonNull(this);
    }

    public static Result<MutateBlock> mutateBlock(List<MutantRow> rows) {
        return Verify.ensure(rows,
                             MutateBlock::distinctIds,
                             ignored -> DUPLICATE_ROW.apply(firstDuplicate(rows)))
                     .map(MutateBlock::keyed);
    }

    /// MU4: completeness is derived over the spec's ids, never over the rows that exist. An id with no row is `NOT-RUN`;
    /// complete only when every id has a row with a verdict, else `INCOMPLETE(n)` with the outcomes.
    public static Result<MutateStatus> completeness(Spec spec, MutateBlock block) {
        return Verify.ensure(spec,
                             candidate -> candidate.kind() == JobKind.MUTATE,
                             NOT_A_MUTATE_SPEC)
                     .map(mutate -> block.statusOver(mutate.mutantIds()));
    }

    public MutantOutcome outcomeOf(String mutantId) {
        return Option.option(rows.get(mutantId)).or(MutantOutcome.NOT_RUN);
    }

    private MutateStatus statusOver(List<String> specIds) {
        var outcomes = specIds.stream().map(id -> MutantRow.mutantRow(id, outcomeOf(id))).toList();
        var open = outcomes.stream().filter(row -> !row.outcome()
                                                       .carriesVerdict()).count();

        return MutateStatus.mutateStatus((int) open, outcomes);
    }

    private static boolean distinctIds(List<MutantRow> rows) {
        return rows.stream()
                   .map(MutantRow::id)
                   .distinct()
                   .count() == rows.size();
    }

    private static String firstDuplicate(List<MutantRow> rows) {
        return rows.stream()
                   .map(MutantRow::id)
                   .filter(id -> rows.stream()
                                     .filter(row -> row.id()
                                                       .equals(id))
                                     .count() > 1)
                   .findFirst()
                   .orElse("");
    }

    private static MutateBlock keyed(List<MutantRow> rows) {
        var keyed = new LinkedHashMap<String, MutantOutcome>();

        rows.forEach(row -> keyed.put(row.id(), row.outcome()));

        return new MutateBlock(keyed);
    }

    /// One row of the block.
    public record MutantRow(String id, MutantOutcome outcome) {
        public MutantRow(String id, MutantOutcome outcome) {
            this.id = id;
            this.outcome = outcome;
            Components.nonNull(this);
        }

        public MutantRow(String id, MutantOutcome outcome) {
            this.id = id;
            this.outcome = outcome;
            Components.nonNull(this);
        }

        public static MutantRow mutantRow(String id, MutantOutcome outcome) {
            return new MutantRow(id, outcome);
        }
    }

    /// MU4's result: `complete`, or `INCOMPLETE(n)` where `n` is the number of spec ids without a verdict, with every id's
    /// outcome.
    public sealed interface MutateStatus {
        record Complete(List<MutantRow> outcomes) implements MutateStatus {
            public Complete(List<MutantRow> outcomes) {
                this.outcomes = outcomes;
                Components.nonNull(this);
            }

            public Complete(List<MutantRow> outcomes) {
                this.outcomes = outcomes;
                Components.nonNull(this);
            }

            public static Complete complete(List<MutantRow> outcomes) {
                return new Complete(List.copyOf(outcomes));
            }
        }

        record Incomplete(int open, List<MutantRow> outcomes) implements MutateStatus {
            public Incomplete(int open, List<MutantRow> outcomes) {
                this.open = open;
                this.outcomes = outcomes;
                Components.nonNull(this);
            }

            public Incomplete(int open, List<MutantRow> outcomes) {
                this.open = open;
                this.outcomes = outcomes;
                Components.nonNull(this);
            }

            public static Incomplete incomplete(int open, List<MutantRow> outcomes) {
                return new Incomplete(open, List.copyOf(outcomes));
            }
        }

        static MutateStatus mutateStatus(int open, List<MutantRow> outcomes) {
            return open == 0
                   ? Complete.complete(outcomes)
                   : Incomplete.incomplete(open, outcomes);
        }
    }
}

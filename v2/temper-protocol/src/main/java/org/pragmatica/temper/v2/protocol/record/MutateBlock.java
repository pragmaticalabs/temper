package org.pragmatica.temper.v2.protocol.record;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.stream.Collectors;
import java.util.function.Predicate;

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
///
/// `killers` (#539) is additive evidence beside the rows: per mutant id, the failing `<classname>#<name>` of its own run: the expected
/// ones first and all of them, then others up to [#MAX_KILLERS] entries in all, each part in lexicographic order; empty for every outcome that is not a kill. No verdict rule reads it (`VerdictRules`,
/// `ExitCodes` read `rows` only). A record from an agent that wrote none reads as `none` (absence is an `Option`), and every `killersOf` is then empty.
public record MutateBlock(Map<String, MutantOutcome> rows, Option<Map<String, List<String>>> killers) {
    /// The most killers kept per mutant (#539), unless more expected tests failed than this.
    public static final int MAX_KILLERS = 5;
    /// The exit code of a mutate unit whose control was red (G6): the CLI table's `control-red` code, which `ExitCodes` takes from here.
    public static final int CONTROL_RED_RC = 16;
    /// The exit code of a mutate unit that refused its job before the control (MU2 `REFUSED(preflight-undecided)`): the CLI table's `refused` code, which `ExitCodes` takes from here.
    public static final int PREFLIGHT_REFUSED_RC = 12;
    private static final Fn1<Cause, String> DUPLICATE_ROW = Causes.forOneValue("Two rows for mutant id %s");

    private static final Fn1<Cause, Spec> NOT_A_MUTATE_SPEC = Causes.forOneValue("Completeness is defined for a mutate spec only: %s");

    public MutateBlock(Map<String, MutantOutcome> rows, Option<Map<String, List<String>>> killers) {
        this.rows = Map.copyOf(rows);
        this.killers = killers;
        Components.nonNull(this);
    }

    /// A block of rows with no killers (an older agent's, or a caller that has none).
    public static MutateBlock mutateBlock(Map<String, MutantOutcome> rows) {
        return new MutateBlock(rows, Option.none());
    }

    /// The killers of `mutantId`: empty for an id with none recorded.
    public List<String> killersOf(String mutantId) {
        return killers.flatMap(byId -> Option.option(byId.get(mutantId)))
                      .or(List.of());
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
        var killers = new LinkedHashMap<String, List<String>>();

        rows.forEach(row -> keyed.put(row.id(), row.outcome()));
        rows.forEach(row -> killers.put(row.id(), row.killers()));

        return new MutateBlock(keyed,
                               Option.some(Map.copyOf(killers)));
    }

    /// One row of the block; `killers` is #539's evidence, ordered, distinct and cut by [#mutantRow].
    public record MutantRow(String id, MutantOutcome outcome, List<String> killers) {
        public MutantRow(String id, MutantOutcome outcome, List<String> killers) {
            this.id = id;
            this.outcome = outcome;
            this.killers = List.copyOf(killers);
            Components.nonNull(this);
        }

        public static MutantRow mutantRow(String id, MutantOutcome outcome) {
            return new MutantRow(id, outcome, List.of());
        }

        /// Deterministic cut: the failures distinct and sorted; every one `expected` accepts comes first and is kept, the others
        /// fill the row up to [#MAX_KILLERS].
        public static MutantRow mutantRow(String id,
                                          MutantOutcome outcome,
                                          List<String> failures,
                                          Predicate<String> expected) {
            var parts = failures.stream().distinct().sorted().collect(Collectors.partitioningBy(expected));
            var others = parts.get(false).stream().limit(Math.max(0,
                                                                  MAX_KILLERS - parts.get(true).size()));

            return new MutantRow(id,
                                 outcome,
                                 Stream.concat(parts.get(true).stream(),
                                               others).toList());
        }

        /// A row read back as it was sealed: its killers are already ordered and cut, so they stay as written.
        public static MutantRow sealedRow(String id, MutantOutcome outcome, List<String> killers) {
            return new MutantRow(id, outcome, killers);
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

package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the driver runs: the mutant definitions in order, the Maven argv of every build, and the spec's `pl` (MU5 reads it). A job
/// has at least one mutant and names each id once, so no mutant has two rows.
public record MutateJob(List<MutantDef> definitions, List<String> argv, String pl) {
    private static final Cause NO_MUTANTS = Causes.cause("A mutate job lists at least one mutant");

    private static final Fn1<Cause, String> DUPLICATE = Causes.forOneValue("A mutate job names mutant id %s twice");

    public MutateJob(List<MutantDef> definitions, List<String> argv, String pl) {
        this.definitions = List.copyOf(definitions);
        this.argv = List.copyOf(argv);
        this.pl = pl;
        Components.nonNull(this);
    }

    public static Result<MutateJob> mutateJob(List<MutantDef> definitions, List<String> argv, String pl) {
        return Verify.ensure(definitions,
                             list -> !list.isEmpty(),
                             _ -> NO_MUTANTS)
                     .flatMap(list -> Verify.ensure(list,
                                                    MutateJob::distinctIds,
                                                    _ -> DUPLICATE.apply(firstDuplicate(list))))
                     .map(list -> new MutateJob(list, argv, pl));
    }

    /// Every class the definitions expect: what the control must show ran.
    public List<String> expectAll() {
        return definitions.stream()
                          .flatMap(definition -> definition.expect()
                                                           .stream())
                          .distinct()
                          .toList();
    }

    /// The argv of a mutant's build: the control's, plus the MU5 flag a multi-module spec adds.
    public List<String> mutantArgv() {
        return Stream.concat(argv.stream(),
                             MutateArgs.failureIgnore(pl, argv).stream())
                     .toList();
    }

    private static boolean distinctIds(List<MutantDef> list) {
        return list.stream()
                   .map(MutantDef::id)
                   .distinct()
                   .count() == list.size();
    }

    private static String firstDuplicate(List<MutantDef> list) {
        return list.stream()
                   .map(MutantDef::id)
                   .filter(id -> list.stream()
                                     .filter(other -> other.id()
                                                           .equals(id))
                                     .count() > 1)
                   .findFirst()
                   .orElse("");
    }
}

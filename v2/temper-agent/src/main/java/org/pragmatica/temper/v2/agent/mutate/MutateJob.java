package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the driver runs: the mutant definitions in order, the Maven argv of every build, and the spec's `pl` (MU5 reads it).
public record MutateJob(List<MutantDef> definitions, List<String> argv, String pl) {
    public MutateJob(List<MutantDef> definitions, List<String> argv, String pl) {
        this.definitions = List.copyOf(definitions);
        this.argv = List.copyOf(argv);
        this.pl = pl;
        Components.nonNull(this);
    }

    public static Result<MutateJob> mutateJob(List<MutantDef> definitions, List<String> argv, String pl) {
        return Result.success(new MutateJob(definitions, argv, pl));
    }
}

package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;
import java.util.Set;


/// The Maven arguments only a mutate run adds. MU5 (D1299, #162): a multi-module spec (`-am`/`-amd` in its extra arguments or a
/// comma list in `pl`) runs its MUTANT builds with `-Dmaven.test.failure.ignore=true`, so a red upstream module does not stop
/// the downstream ones; a spec that already carries the flag is not given it twice.
public sealed interface MutateArgs {
    String FAILURE_IGNORE = "-Dmaven.test.failure.ignore=true";

    static List<String> failureIgnore(String pl, List<String> extra) {
        return multiModule(pl, extra) && !extra.contains(FAILURE_IGNORE)
               ? List.of(FAILURE_IGNORE)
               : List.of();
    }

    static boolean multiModule(String pl, List<String> extra) {
        return pl.contains(",") || extra.stream()
                                        .anyMatch(MutateArgs::alsoMake);
    }

    static boolean alsoMake(String argument) {
        return Set.of("-am", "-amd", "--also-make", "--also-make-dependents").contains(argument);
    }

    record unused() implements MutateArgs {}
}

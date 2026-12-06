package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.mutate.MutantDef;


/// The mutant definitions of a mutate unit (C-S6-DEFS): a file of the prepared workspace, read only from there.
public sealed interface WorkspaceMutants {
    static Result<List<MutantDef>> read(Path workspace, String relative) {
        return Result.success(List.of());
    }

    /// MU2: a definitions file that cannot be read from the workspace refuses the ticket before the control.
    record Refused(String reason, String message) implements Cause {
        public static Refused refused(String reason) {
            return new Refused(reason, "REFUSED(preflight-undecided): " + reason);
        }
    }

    record unused() implements WorkspaceMutants {}
}

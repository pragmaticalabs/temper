package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// STUB (RED commit): the process seam, not implemented yet.
@FunctionalInterface
interface Runner {
    Result<Completed> run(Path program, List<String> arguments);

    static Result<Completed> process(Path program, List<String> arguments) {
        return Causes.cause("stub: not implemented").result();
    }
}

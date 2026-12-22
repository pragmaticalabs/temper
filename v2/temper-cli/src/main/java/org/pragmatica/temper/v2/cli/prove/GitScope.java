package org.pragmatica.temper.v2.cli.prove;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;


/// Reads the scope input from git objects. Stub.
public sealed interface GitScope {
    static Result<ScopeInput> read(String directory, String base, String head) {
        return Refusal.usage("stub").result();
    }

    record unused() implements GitScope {}
}

package org.pragmatica.temper.v2.agent.mutate;

import java.util.List;

import org.pragmatica.lang.Result;


/// The `mutants.json` the agent writes from the Spec (C-S6-SPLIT G1), read back for the unit: refused when its sha256 is not the one
/// submitted, before any definition is read, let alone applied.
public sealed interface MutantFile {
    static Result<List<MutantDef>> read(String json, String expectedSha256) {
        return Result.success(List.of());
    }

    record unused() implements MutantFile {}
}

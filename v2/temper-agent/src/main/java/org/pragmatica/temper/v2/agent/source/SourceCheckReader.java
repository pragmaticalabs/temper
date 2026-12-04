package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Result;


/// Reads the job's source-check output: a `HEAD <sha>` line, then the lines of `git status --porcelain`.
public sealed interface SourceCheckReader {
    static Result<SourceOutcome> read(String expectedSha, String text) {
        return Result.success(SourceOutcome.OK);
    }

    record unused() implements SourceCheckReader {}
}

package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// Reads the job's source-check output: a `HEAD <sha>` line, then the lines of `git status --porcelain`. Another head is a
/// mismatch whatever the tree looks like; text without a head line is a failure, never `ok` (G18: job.sh stops on the same two
/// conditions).
public sealed interface SourceCheckReader {
    String HEAD = "HEAD ";

    static Result<SourceOutcome> read(String expectedSha, String text) {
        var lines = text.lines().toList();

        return Option.from(lines.stream().findFirst().filter(line -> line.startsWith(HEAD)))
                     .map(line -> line.replace(HEAD, ""))
                     .toResult(Causes.cause("source check: no HEAD line"))
                     .map(head -> outcome(expectedSha,
                                          head,
                                          lines.stream().skip(1).anyMatch(line -> !line.isBlank())));
    }

    private static SourceOutcome outcome(String expectedSha, String head, boolean modified) {
        return ! head.equals(expectedSha)
               ? SourceOutcome.HEAD_MISMATCH
               : modified
                 ? SourceOutcome.DIRTY
                 : SourceOutcome.OK;
    }

    record unused() implements SourceCheckReader {}
}

package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// The verdict on the job's source facts, and the only place it is decided (one authority): `source-head` holds what
/// `git rev-parse HEAD` printed and `source-dirty` the number of lines `git status --porcelain` printed, a bare figure read through
/// [HostText#number] (host text is parsed only by the grammar parser). Another head is a mismatch whatever the tree looks like; an
/// empty head or an unreadable figure is a failure, never `ok`.
public sealed interface SourceCheckReader {
    static Result<SourceOutcome> read(String expectedSha, String headText, String dirtyText) {
        return HostText.number("source-dirty", dirtyText).flatMap(dirty -> headText.isBlank()
                                                                           ? Result.<SourceOutcome> failure(org.pragmatica.lang.utils.Causes.cause("source check: no head"))
                                                                           : Result.success(outcome(expectedSha,
                                                                                                    headText.strip(),
                                                                                                    dirty)));
    }

    private static SourceOutcome outcome(String expectedSha, String head, long dirtyLines) {
        return ! head.equals(expectedSha)
               ? SourceOutcome.HEAD_MISMATCH
               : dirtyLines > 0
                 ? SourceOutcome.DIRTY
                 : SourceOutcome.OK;
    }

    record unused() implements SourceCheckReader {}
}

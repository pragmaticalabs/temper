package org.pragmatica.temper.v2.cli.github;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One read of a pull request: `nodeId` is the GraphQL id the two writes take, `headOid` the full head commit, `inQueue` whether a merge-queue entry exists.
public record PullView(String nodeId,
                       PullState state,
                       String baseRef,
                       String headOid,
                       boolean draft,
                       Option<UtcInstant> mergedAt,
                       boolean inQueue) {
    public static PullView pullView(String nodeId,
                                    PullState state,
                                    String baseRef,
                                    String headOid,
                                    boolean draft,
                                    Option<UtcInstant> mergedAt,
                                    boolean inQueue) {
        return new PullView(nodeId, state, baseRef, headOid, draft, mergedAt, inQueue);
    }
}

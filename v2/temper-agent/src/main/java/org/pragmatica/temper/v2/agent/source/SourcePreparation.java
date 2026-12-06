package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;


/// The workspace of an offer made or refused before the offer is accepted: a failure is a `SourceError` the book lists under `refused[]`.
public interface SourcePreparation {
    Result<Unit> prepared(Offer offer);
}

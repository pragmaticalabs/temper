package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.net.http.HttpClient;

import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;


/// `GET /agent/v1/sources/<sha256>` over `java.net.http`, the key in `X-API-Key`.
public sealed interface HttpSourceFetch {
    static SourceFetch httpSourceFetch(HttpClient client, URI controller, AgentKey key) {
        return sha256 -> SourceError.NotFetched.notFetched(sha256, "not implemented").result();
    }

    record unused() implements HttpSourceFetch {}
}

package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.net.http.HttpClient;

import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.upload.RecordTransport;
import org.pragmatica.temper.v2.agent.upload.UploadError;


/// STUB (red first).
public sealed interface HttpRecordTransport {
    String ROUTE = "/agent/v1/records/";

    static RecordTransport httpRecordTransport(HttpClient client, URI controller, AgentKey key) {
        return (id, record, archive) -> UploadError.Unreachable.unreachable(id.value(), "not built").result();
    }

    record unused() implements HttpRecordTransport {}
}

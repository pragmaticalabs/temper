package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.temperd.agents.Agents.Source;
import org.pragmatica.temper.v2.temperd.agents.Agents.SourceRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.StoreRequest;


/// The blob store on the `blobs` table (`sha256`, `content`, `size`, `last_ref_at`). The controller names a blob by the SHA-256 of
/// its bytes, so the same bytes twice are one row (the second ingest only refreshes `last_ref_at`). One statement per operation:
/// there is nothing to roll back.
sealed interface BlobStore {
    String INSERT = "INSERT INTO blobs(sha256, content, size, last_ref_at) VALUES (?, ?, ?, now())"
                  + " ON CONFLICT (sha256) DO UPDATE SET last_ref_at = now()";

    String SELECT = "SELECT content FROM blobs WHERE sha256 = ?";

    static Promise<String> store(SqlConnector connector, StoreRequest request) {
        return Sha256.hex(request.content())
                     .async()
                     .flatMap(sha -> insert(connector,
                                            request.content(),
                                            sha));
    }

    static Promise<Option<Source>> source(SqlConnector connector, SourceRequest request) {
        return connector.queryOptional(SELECT,
                                       row -> row.getBytes("content")
                                                 .map(Source::source),
                                       request.sha256());
    }

    private static Promise<String> insert(SqlConnector connector, byte[] content, String sha) {
        return connector.update(INSERT,
                                sha,
                                content,
                                (long) content.length)
                        .map(_ -> sha);
    }

    record unused() implements BlobStore {}
}

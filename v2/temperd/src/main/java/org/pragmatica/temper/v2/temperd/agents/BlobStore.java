package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.temperd.agents.Agents.Source;
import org.pragmatica.temper.v2.temperd.agents.Agents.SourceRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.StoreRequest;
import org.pragmatica.temper.v2.temperd.rows.Blobs;
import org.pragmatica.temper.v2.temperd.rows.Sha256;


/// The bundle routes of the agents slice over [Blobs] (which holds every SQL over `blobs`). The controller names a bundle by the SHA-256
/// of its bytes, so the same bytes twice are one row (the second ingest only refreshes `last_ref_at`). One statement per operation:
/// there is nothing to roll back. No row is no source.
sealed interface BlobStore {
    static Promise<String> store(SqlConnector connector, StoreRequest request) {
        return Sha256.hex(request.content())
                     .async()
                     .flatMap(sha -> Blobs.insertBundle(connector,
                                                        sha,
                                                        request.content())
                                          .map(_ -> sha));
    }

    static Promise<Option<Source>> source(SqlConnector connector, SourceRequest request) {
        return Blobs.read(connector,
                          request.sha256())
                    .map(found -> found.map(Source::source));
    }

    record unused() implements BlobStore {}
}

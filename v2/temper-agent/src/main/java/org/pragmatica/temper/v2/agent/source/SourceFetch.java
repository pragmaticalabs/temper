package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Result;


/// SEAM (source bundle WP): the bytes the controller holds under a sha256 (`GET /agent/v1/sources/<sha256>`, design 11.1). The
/// adapter talks HTTP; the workspace never does. The bytes are not trusted: the workspace hashes them.
public interface SourceFetch {
    Result<byte[]> fetch(String sha256);
}

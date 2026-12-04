package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;


/// The controller's accepts, as the gate reads and writes them. `find` is keyed by the whole `(pr, sha)`; a failed call is an `AcceptsError`,
/// never an absent row. `post` answers the stored row and how the post stands to it (written, exists, conflict: a 409 is an answer).
public interface Accepts {
    Result<Option<Accept>> find(long pr, String sha);
    Result<AcceptAnswer> post(AcceptPost post);
}

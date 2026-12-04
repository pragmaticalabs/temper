package org.pragmatica.temper.v2.cli.gate;

import java.time.Duration;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.accept.AcceptPost;


/// The accepts over the controller's routes with `java.net.http`, the key in `X-API-Key`. MARKED GUESS: a one-class client until s5m's
/// `ControllerClient` is on this branch, then it folds into it. STUB (S7 WP3 red).
public record AcceptsHttp(String baseUrl, String key, Duration timeout) implements Accepts {
    public static AcceptsHttp acceptsHttp(String baseUrl, String key, Duration timeout) {
        return new AcceptsHttp(baseUrl, key, timeout);
    }

    @Override
    public Result<Option<Accept>> find(long pr, String sha) {
        return AcceptsError.Protocol.protocol("not implemented").result();
    }

    @Override
    public Result<AcceptAnswer> post(AcceptPost post) {
        return AcceptsError.Protocol.protocol("not implemented").result();
    }
}

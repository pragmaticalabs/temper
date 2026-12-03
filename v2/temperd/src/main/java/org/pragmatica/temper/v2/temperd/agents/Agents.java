package org.pragmatica.temper.v2.temperd.agents;

import org.pragmatica.aether.resource.db.Sql;
import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.aether.slice.annotation.Slice;
import org.pragmatica.lang.Promise;


/// The Agents slice (design 11.1, `/agent/v1/`). This lane: the poll. A slice reads rows, calls the core (`PollRound`) and writes
/// rows in ONE transaction; every rule lives in `temper-controller`. The wire bodies are the protocol's JSON, carried as text
/// through the slice boundary: the routes ([AgentsRoutes]) cannot hand a generated codec the protocol's types.
@Slice
public interface Agents {
    /// The poll of host `host` (the name of the agent key, MARKED GUESS) with the raw JSON `body`.
    record PollRequest(String host, String body) {
        public static PollRequest pollRequest(String host, String body) {
            return new PollRequest(host, body);
        }
    }

    /// The answer: an HTTP `status` and its JSON `body`. `410` (the host is retired) and `400` (the body is no poll) are positive
    /// statements, so they are replies; a database failure is a failure of the call.
    record PollReply(int status, String body) {
        public static final int OK = 200;
        public static final int BAD_REQUEST = 400;
        public static final int GONE = 410;

        public static PollReply pollReply(int status, String body) {
            return new PollReply(status, body);
        }

        public static PollReply ok(String body) {
            return new PollReply(OK, body);
        }

        public static PollReply badRequest(String message) {
            return new PollReply(BAD_REQUEST, message);
        }

        public static PollReply gone() {
            return new PollReply(GONE, "The host is retired");
        }
    }

    Promise<PollReply> poll(PollRequest request);

    static Agents agents(@Sql SqlConnector connector) {
        return request -> PollTransaction.poll(connector, request);
    }
}

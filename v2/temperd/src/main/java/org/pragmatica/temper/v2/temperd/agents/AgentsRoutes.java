package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.RequestSecurity;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.ContentCategory;
import org.pragmatica.http.ContentType;
import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.RequestContext;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollRequest;


/// The hand-written routes of the Agents slice, role `agent`. The body is read as raw bytes and parsed by the protocol's codecs
/// inside the slice (a generated route cannot carry the protocol's types); the answer is the slice's JSON text, sent as it is.
public record AgentsRoutes() implements SliceRouterFactory<Agents> {
    static final String AGENT_ROLE = "agent";
    static final String KEY_PREFIX = "api-key:";
    /// The answer is the protocol's JSON, already written: a BINARY content type sends the text as it is.
    static final ContentType JSON_TEXT = ContentType.contentType("application/json", ContentCategory.BINARY);

    /// A reply that is not `200`: its status is the answer's.
    record Refused(HttpStatus status, String message) implements HttpError {
        static Refused refused(HttpStatus status, String message) {
            return new Refused(status, message);
        }
    }

    @Override
    public Class<Agents> sliceType() {
        return Agents.class;
    }

    @Override
    public int routeSecurityContract() {
        return SliceRouterFactory.ROUTE_SECURITY_CONTRACT;
    }

    @Override
    public SliceRouter create(Agents slice) {
        return create(slice, JsonMapper.defaultJsonMapper());
    }

    @Override
    public SliceRouter create(Agents slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(Agents slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return SliceRouter.sliceRouter(RouteSource.routeSource(pollRoute(slice)),
                                       ErrorMapper.defaultMapper(),
                                       jsonMapper,
                                       mountMode);
    }

    private static Route<String> pollRoute(Agents slice) {
        return Route.<String> post("/agent/v1/poll")
                    .to(request -> poll(slice, request))
                    .withSecurity(SecurityPolicy.roleRequired(AGENT_ROLE))
                    .as(JSON_TEXT);
    }

    private static Promise<String> poll(Agents slice, RequestContext request) {
        return slice.poll(PollRequest.pollRequest(hostOf(request),
                                                  new String(request.body(),
                                                             StandardCharsets.UTF_8)))
                    .flatMap(AgentsRoutes::answered);
    }

    /// MARKED GUESS: the agent key's name is the host's name (`[api_keys.<host>]`).
    private static String hostOf(RequestContext request) {
        return Option.option(RequestSecurity.securityOf(request).principal().value())
                     .filter(principal -> principal.startsWith(KEY_PREFIX))
                     .map(principal -> principal.substring(KEY_PREFIX.length()))
                     .or("");
    }

    private static Promise<String> answered(PollReply reply) {
        return reply.status() == PollReply.OK
               ? Promise.success(reply.body())
               : Refused.refused(status(reply.status()),
                                 reply.body())
                        .promise();
    }

    private static HttpStatus status(int code) {
        return code == PollReply.GONE
               ? HttpStatus.GONE
               : HttpStatus.BAD_REQUEST;
    }
}

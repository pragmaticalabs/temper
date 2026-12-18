package org.pragmatica.temper.v2.temperd.agents;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.RequestSecurity;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.ContentCategory;
import org.pragmatica.http.ContentType;
import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.Handler;
import org.pragmatica.http.routing.PathParameter;
import org.pragmatica.http.routing.RequestContext;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.http.routing.SuccessSpec;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.PollRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordFetch;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordReply;
import org.pragmatica.temper.v2.temperd.agents.Agents.RecordRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.SourceRequest;
import org.pragmatica.temper.v2.temperd.agents.Agents.StoreRequest;


/// The hand-written routes of the Agents slice, role `agent`. The body is read as raw bytes and parsed by the protocol's codecs
/// inside the slice (a generated route cannot carry the protocol's types); the answer is the slice's JSON text, sent as it is.
public record AgentsRoutes() implements SliceRouterFactory<Agents> {
    static final String AGENT_ROLE = "agent";
    static final String SUBMIT_ROLE = "submit";
    static final String KEY_PREFIX = "api-key:";
    /// The built-in key names: none of them is a host's key, whatever its roles (CTO 2026-12-10).
    static final Set<String> RESERVED_KEY_NAMES = Set.of("agent", "tunnel", "submit", "admin");
    static final String NOT_A_HOST = "the key names no host: a poll needs the host's own agent key";
    /// The answer is the protocol's JSON, already written: a BINARY content type sends the text as it is.
    static final ContentType JSON_TEXT = ContentType.contentType("application/json", ContentCategory.BINARY);
    /// A blob is sent as it is stored.
    static final ContentType OCTETS = ContentType.contentType("application/octet-stream", ContentCategory.BINARY);
    /// The `sha256` a blob ingest answers.
    static final ContentType TEXT = ContentType.contentType("text/plain", ContentCategory.TEXT);

    /// A reply that is not `200`: its status is the answer's.
    record Refused(HttpStatus status, String message) implements HttpError {
        static Refused refused(HttpStatus status, String message) {
            return new Refused(status, message);
        }
    }

    /// A record reply of `409` (#453): the message is the problem `detail`, because the frozen router renders only an error's origin as the detail. It is the wire name of a `ConflictReason` when the
    /// refusal has one (the agent tells "not stated yet", which heals, from "ticket sealed", which never does), the refusal's own text otherwise.
    record Conflicted(String message) implements HttpError {
        static Conflicted conflicted(String message) {
            return new Conflicted(message);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
        }
    }

    /// A poll reply that is not `200` (#238): the status is the answer's and the message is the problem `detail`, because the frozen router
    /// renders only an error's origin as the detail (the status text without one). The message is chosen by the transaction: the intake bound's
    /// text (its measure, what was found and the limit), the generic text for a body that is no poll (its cause can quote the body), or the
    /// fixed text of a retired host. Only the poll route widens its detail: [Refused] stays as it was for the record and read routes.
    record PollRefused(HttpStatus status, String message) implements HttpError {
        static PollRefused pollRefused(HttpStatus status, String message) {
            return new PollRefused(status, message);
        }

        @Override
        public Option<Cause> source() {
            return Option.some(Causes.cause(message));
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
        return FaultLog.router(RouteSource.routeSource(pollRoute(slice),
                                                       recordRoute(slice),
                                                       ingestRoute(slice),
                                                       sourceRoute(slice),
                                                       recordReadRoute(slice)),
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

    /// `201` stored; a repeat of the stored hash answers `200` through [Refused] (MARKED GUESS: the route declares `201`, and a
    /// success has one status).
    private static Route<String> recordRoute(Agents slice) {
        return Route.withRequestContext(Route.<Handler<String>> put("/agent/v1/records/")
                                             .withPath(PathParameter.aString())
                                             .to(id -> Promise.success(request -> upload(slice, id, request)))
                                             .withSecurity(SecurityPolicy.roleRequired(AGENT_ROLE))
                                             .as(JSON_TEXT)).withSuccess(SuccessSpec.successSpec(RecordReply.STORED));
    }

    /// MARKED GUESS (lane s3-d): `POST /api/v1/sources`, role `submit`, the raw bytes; the answer is the `sha256` as text.
    private static Route<String> ingestRoute(Agents slice) {
        return Route.<String> post("/api/v1/sources")
                    .to(request -> slice.store(StoreRequest.storeRequest(request.body())))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .as(TEXT);
    }

    /// MARKED GUESS (RP-B 14b; the design names no read route): `GET /api/v1/records/{id}`, role `submit`; the answer is the JSON
    /// `{"sha256", "record"}` with `record` the exact stored text as a JSON string (the log is WP-LOGLANE).
    private static Route<String> recordReadRoute(Agents slice) {
        return Route.<String> get("/api/v1/records/")
                    .withPath(PathParameter.aString())
                    .to(id -> record(slice, id))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .as(JSON_TEXT);
    }

    private static Promise<String> record(Agents slice, String id) {
        return slice.record(RecordFetch.recordFetch(id))
                    .flatMap(found -> found.fold(() -> Refused.refused(HttpStatus.NOT_FOUND, "No record " + id).<String> promise(),
                                                 served -> Wire.MAPPER.writeAsString(served).async()));
    }

    private static Route<byte[]> sourceRoute(Agents slice) {
        return Route.<byte[]> get("/agent/v1/sources/")
                    .withPath(PathParameter.aString())
                    .to(sha -> source(slice, sha))
                    .withSecurity(SecurityPolicy.roleRequired(AGENT_ROLE))
                    .as(OCTETS);
    }

    private static Promise<byte[]> source(Agents slice, String sha) {
        return slice.source(SourceRequest.sourceRequest(sha))
                    .flatMap(blob -> blob.fold(() -> Refused.refused(HttpStatus.NOT_FOUND, "No source " + sha).<byte[]> promise(),
                                               found -> Promise.success(found.content())));
    }

    private static Promise<String> upload(Agents slice, String id, RequestContext request) {
        return hostOf(request).fold(() -> Refused.refused(HttpStatus.FORBIDDEN, NOT_A_HOST).<String> promise(),
                                    host -> slice.upload(RecordRequest.recordRequest(host,
                                                                                     id,
                                                                                     new String(request.body(),
                                                                                                StandardCharsets.UTF_8)))
                                                 .flatMap(AgentsRoutes::stored));
    }

    private static Promise<String> stored(RecordReply reply) {
        return reply.status() == RecordReply.STORED
               ? Promise.success(reply.body())
               : refusal(reply).promise();
    }

    private static HttpError refusal(RecordReply reply) {
        return reply.status() == RecordReply.CONFLICT
               ? Conflicted.conflicted(reply.body())
               : Refused.refused(recordStatus(reply.status()), reply.body());
    }

    private static HttpStatus recordStatus(int code) {
        return switch (code) {
            case RecordReply.REPEATED -> HttpStatus.OK;
            case RecordReply.NOT_FOUND -> HttpStatus.NOT_FOUND;
            case RecordReply.CONFLICT -> HttpStatus.CONFLICT;
            case RecordReply.GONE -> HttpStatus.GONE;
            case RecordReply.TOO_LARGE -> HttpStatus.REQUEST_ENTITY_TOO_LARGE;
            default -> HttpStatus.BAD_REQUEST;
        };
    }

    private static Promise<String> poll(Agents slice, RequestContext request) {
        return hostOf(request).fold(() -> PollRefused.pollRefused(HttpStatus.FORBIDDEN, NOT_A_HOST).promise(),
                                    host -> slice.poll(PollRequest.pollRequest(host,
                                                                               new String(request.body(),
                                                                                          StandardCharsets.UTF_8)))
                                                 .flatMap(AgentsRoutes::answered));
    }

    /// The host is the agent key's name (CTO 2026-12-10, per-host keys minted by `temper-keys host`): the key name is the
    /// environment-safe form of the host id, `_` for `-` (TERRA_API_KEYS__CLOUDBB_14__KEY names `cloudbb-14`; a host id has no
    /// `_`, so the mapping is one-to-one). A built-in key name (the retired shared `agent`, `tunnel`, `submit`, `admin`) names no host.
    private static Option<String> hostOf(RequestContext request) {
        return Option.option(RequestSecurity.securityOf(request).principal().value())
                     .filter(principal -> principal.startsWith(KEY_PREFIX))
                     .map(principal -> principal.substring(KEY_PREFIX.length()))
                     .filter(name -> !RESERVED_KEY_NAMES.contains(name))
                     .map(name -> name.replace('_', '-'));
    }

    private static Promise<String> answered(PollReply reply) {
        return reply.status() == PollReply.OK
               ? Promise.success(reply.body())
               : PollRefused.pollRefused(status(reply.status()),
                                         reply.body())
                            .promise();
    }

    private static HttpStatus status(int code) {
        return code == PollReply.GONE
               ? HttpStatus.GONE
               : HttpStatus.BAD_REQUEST;
    }
}

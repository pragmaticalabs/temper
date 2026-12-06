package org.pragmatica.temper.v2.temperd.gate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityContextHolder;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.QueryParameter;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.http.routing.SuccessSpec;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.accept.Accept;
import org.pragmatica.temper.v2.protocol.accept.AcceptAnswer;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.gate.Gate.Lookup;
import org.pragmatica.temper.v2.temperd.gate.Gate.PostCommand;
import org.pragmatica.temper.v2.temperd.gate.GateError.Answered;
import org.pragmatica.temper.v2.temperd.gate.GateError.Forbidden;


/// The hand-written routes of the Gate slice, registered through `META-INF/services`: `POST /api/v1/accepts`, role `admin` (G3), answers
/// `201` written, `200` exists, `409` conflict, each with the [AcceptAnswer] as JSON (MARKED GUESS G2: the design names the routes, not
/// the statuses); `GET /api/v1/accepts?pr=&sha=`, roles `admin` and `submit` (G3), answers the JSON list of the rows at the key, none or
/// one. A part that is no key or no post is `400`.
///
/// Each route's allowed role set is declared once, here ([#POST_ROLES], [#GET_ROLES]); the router's policy is derived from it and the
/// handler checks it again before the slice runs (C-V210-ROLES). A router policy holds one role, so a route of one role is
/// `roleRequired(role)` at the router, and a route of several is `apiKeyRequired()` there and the handler's check decides: the `admin`
/// key reads without carrying the `submit` role, and any other role is refused with `403` before any SQL.
public record GateRoutes() implements SliceRouterFactory<Gate> {
    static final Set<String> POST_ROLES = Set.of("admin");
    static final Set<String> GET_ROLES = Set.of("admin", "submit");

    @Override
    public Class<Gate> sliceType() {
        return Gate.class;
    }

    @Override
    public int routeSecurityContract() {
        return SliceRouterFactory.ROUTE_SECURITY_CONTRACT;
    }

    @Override
    public SliceRouter create(Gate slice) {
        return create(slice, ProtocolJson.mapper());
    }

    @Override
    public SliceRouter create(Gate slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(Gate slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return FaultLog.router(RouteSource.routeSource(postRoute(slice), getRoute(slice)),
                               ErrorMapper.defaultMapper(),
                               ProtocolJson.mapper(),
                               mountMode);
    }

    private static Route<AcceptAnswer> postRoute(Gate slice) {
        return Route.<AcceptAnswer> post("/api/v1/accepts")
                    .to(request -> admits(POST_ROLES).flatMap(unit -> slice.post(PostCommand.postCommand(new String(request.body(),
                                                                                                                    StandardCharsets.UTF_8))))
                                         .flatMap(GateRoutes::served))
                    .withSecurity(policy(POST_ROLES))
                    .asJson()
                    .withSuccess(SuccessSpec.successSpec(HttpStatus.CREATED.code()));
    }

    private static Route<List<Accept>> getRoute(Gate slice) {
        return Route.<List<Accept>> get("/api/v1/accepts")
                    .withQuery(QueryParameter.aString("pr"),
                               QueryParameter.aString("sha"))
                    .to((pr, sha) -> admits(GET_ROLES).flatMap(unit -> slice.find(Lookup.lookup(pr.or(""),
                                                                                                sha.or("")))))
                    .withSecurity(policy(GET_ROLES))
                    .asJson();
    }

    /// The router's policy of a route: its one role, or any API key when the route holds several (the handler's check decides those).
    private static SecurityPolicy policy(Set<String> roles) {
        return roles.size() == 1
               ? SecurityPolicy.roleRequired(roles.iterator().next())
               : SecurityPolicy.apiKeyRequired();
    }

    /// The handler's check of a route's role set, run before the slice: the caller's security context (bound by the server around the
    /// dispatch) must be authenticated and carry one of `roles`; no context is a refusal.
    private static Promise<Unit> admits(Set<String> roles) {
        return SecurityContextHolder.currentContext()
                                    .filter(context -> context.isAuthenticated() && roles.stream()
                                                                                         .anyMatch(context::hasRole))
                                    .toResult(Forbidden.forbidden("accepts"))
                                    .map(context -> Unit.unit())
                                    .async();
    }

    /// A written answer is the route's `201`; the other two are positive statements with their own status, carried as an error answer
    /// whose message is the answer's JSON.
    private static Promise<AcceptAnswer> served(AcceptAnswer answer) {
        return switch (answer.outcome()) {
            case WRITTEN -> Promise.success(answer);
            case EXISTS -> answered(HttpStatus.OK, answer);
            case CONFLICT -> answered(HttpStatus.CONFLICT, answer);
        };
    }

    private static Promise<AcceptAnswer> answered(HttpStatus status, AcceptAnswer answer) {
        return ProtocolJson.mapper()
                           .writeAsString(answer)
                           .async()
                           .flatMap(json -> Answered.answered(status, json).promise());
    }
}

package org.pragmatica.temper.v2.temperd.admin;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.RequestSecurity;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.Handler;
import org.pragmatica.http.routing.PathParameter;
import org.pragmatica.http.routing.RequestContext;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.controller.ControllerError.HostTransitionRefused;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.BookingCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.CancelCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.HostCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.PrioCommand;

import static org.pragmatica.lang.Option.option;


/// The hand-written routes of the Admin slice, registered through `META-INF/services`, every one role `admin` and a POST (the
/// pattern of [org.pragmatica.temper.v2.temperd.agents.AgentsRoutes]: the request context hands the key and the query). The
/// `cause` is the query parameter `cause` (MARKED GUESS: the design fixes the argument, not its place on the wire; an absent one reads
/// as empty and is refused by the slice, before any write). The key is the name of the Terra key used, read from the principal
/// (`api-key:<name>`, MARKED GUESS as the agent's host name is). Routes (verbs of design 11.1; the admin cancel and the lane priority's
/// `prio` query parameter are MARKED GUESSES):
/// `POST /api/v1/hosts/{h}/{drain|undrain|retire|readmit}`, `POST /api/v1/admin/tickets/{id}/cancel` (the submit role's
/// `POST /api/v1/tickets/{id}/cancel` stays the lane's own), `POST /api/v1/lanes/{l}/prio?prio=N`.
/// `POST /api/v1/admin/booking/{off|shadow|on}` (#576).
/// The core's refusals keep their own types and get their status here: a transition the host's state does not allow and a cancel of
/// a sealed ticket are `409`.
public record AdminRoutes() implements SliceRouterFactory<Admin> {
    static final String ADMIN_ROLE = "admin";
    static final String KEY_PREFIX = "api-key:";
    static final String CAUSE = "cause";
    static final String PRIO = "prio";

    @Override
    public Class<Admin> sliceType() {
        return Admin.class;
    }

    @Override
    public int routeSecurityContract() {
        return SliceRouterFactory.ROUTE_SECURITY_CONTRACT;
    }

    @Override
    public SliceRouter create(Admin slice) {
        return create(slice, ProtocolJson.mapper());
    }

    @Override
    public SliceRouter create(Admin slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(Admin slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return FaultLog.router(RouteSource.routeSource(hostRoute("drain", slice::drain),
                                                       hostRoute("undrain", slice::undrain),
                                                       hostRoute("retire", slice::retire),
                                                       hostRoute("readmit", slice::readmit),
                                                       cancelRoute(slice),
                                                       prioRoute(slice),
                                                       bookingRoute(slice)),
                               errors(),
                               ProtocolJson.mapper(),
                               mountMode);
    }

    static ErrorMapper errors() {
        return AdminRoutes::mapped;
    }

    private static HttpError mapped(Cause cause) {
        return refusedByState(cause)
               ? HttpStatus.CONFLICT.with(cause)
               : ErrorMapper.defaultMapper().map(cause);
    }

    private static boolean refusedByState(Cause cause) {
        return cause instanceof HostTransitionRefused || cause instanceof TicketAlreadySealed;
    }

    private static Route<Acted> hostRoute(String verb, Fn1<Promise<Acted>, HostCommand> act) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/hosts/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer(verb))
                                             .to((host, _) -> Promise.success(request -> act.apply(HostCommand.hostCommand(host,
                                                                                                                           keyOf(request),
                                                                                                                           queryOf(request,
                                                                                                                                   CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static Route<Acted> cancelRoute(Admin slice) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/admin/tickets/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer("cancel"))
                                             .to((id, _) -> Promise.success(request -> slice.cancel(CancelCommand.cancelCommand(id,
                                                                                                                                keyOf(request),
                                                                                                                                queryOf(request,
                                                                                                                                        CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static Route<Acted> prioRoute(Admin slice) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/lanes/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer("prio"))
                                             .to((lane, _) -> Promise.success(request -> slice.prio(PrioCommand.prioCommand(lane,
                                                                                                                            queryOf(request,
                                                                                                                                    PRIO),
                                                                                                                            keyOf(request),
                                                                                                                            queryOf(request,
                                                                                                                                    CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static Route<Acted> bookingRoute(Admin slice) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/admin/booking/")
                                             .withPath(PathParameter.aString())
                                             .to(mode -> Promise.success(request -> slice.booking(BookingCommand.bookingCommand(mode,
                                                                                                                                keyOf(request),
                                                                                                                                queryOf(request,
                                                                                                                                        CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static String queryOf(RequestContext request, String name) {
        return Option.from(request.queryParam(name).stream().findFirst()).or("");
    }

    /// The name of the Terra key used: the principal is `api-key:<name>`; anything else reads as no key (the slice refuses it).
    private static String keyOf(RequestContext request) {
        return option(RequestSecurity.securityOf(request).principal().value()).filter(principal -> principal.startsWith(KEY_PREFIX))
                     .map(principal -> principal.substring(KEY_PREFIX.length()))
                     .or("");
    }
}

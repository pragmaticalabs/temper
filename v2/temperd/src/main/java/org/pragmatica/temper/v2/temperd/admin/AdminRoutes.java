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
import org.pragmatica.temper.v2.controller.ControllerError.OverbookBelowFloor;
import org.pragmatica.temper.v2.controller.ControllerError.OverbookOutOfRange;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.admin.Admin.Acted;
import org.pragmatica.temper.v2.temperd.admin.Admin.BookingCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.CancelCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.HostCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.MemoryLimitCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.OverbookCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.SmallSlotCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.PrioCommand;
import org.pragmatica.temper.v2.temperd.admin.Admin.RepoCommand;

import static org.pragmatica.lang.Option.option;


/// The hand-written routes of the Admin slice, registered through `META-INF/services`, every one role `admin` and a POST (the
/// pattern of [org.pragmatica.temper.v2.temperd.agents.AgentsRoutes]: the request context hands the key and the query). The
/// `cause` is the query parameter `cause` (MARKED GUESS: the design fixes the argument, not its place on the wire; an absent one reads
/// as empty and is refused by the slice, before any write). The key is the name of the Terra key used, read from the principal
/// (`api-key:<name>`, MARKED GUESS as the agent's host name is). Routes (verbs of design 11.1; the admin cancel and the lane priority's
/// `prio` query parameter are MARKED GUESSES):
/// `POST /api/v1/hosts/{h}/{drain|undrain|retire|readmit|enrol-code}`, `POST /api/v1/admin/tickets/{id}/cancel` (the submit role's
/// `POST /api/v1/tickets/{id}/cancel` stays the lane's own), `POST /api/v1/lanes/{l}/prio?prio=N`.
/// `POST /api/v1/admin/booking/{off|shadow|on}` (#576).
/// `POST /api/v1/hosts/{h}/overbook?percent=N&jobs=N`, or `?percent=off` (O-1224; the place of the values is a MARKED GUESS).
/// `POST /api/v1/hosts/{h}/small-slot?set=on|off` (temper#624; MARKED GUESS likewise).
/// `POST /api/v1/hosts/{h}/memory-limit?gib=N|off`, `POST /api/v1/admin/repos/add?name=N&url=U`, `POST /api/v1/admin/repos/remove?name=N`.
/// The core's refusals keep their own types and get their status here: a transition the host's state does not allow and a cancel of
/// a sealed ticket are `409`, like an overbooking of a host below the floor; a pair out of its bounds is `400`. Each travels as the origin of its
/// answer, which is what the router renders as the problem detail the CLI prints.
public record AdminRoutes() implements SliceRouterFactory<Admin> {
    static final String ADMIN_ROLE = "admin";
    static final String KEY_PREFIX = "api-key:";
    static final String CAUSE = "cause";
    static final String PRIO = "prio";
    static final String PERCENT = "percent";
    static final String JOBS = "jobs";
    static final String SET = "set";
    static final String GIB = "gib";
    static final String NAME = "name";
    static final String URL = "url";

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
                                                       hostRoute("enrol-code", slice::enrolCode),
                                                       cancelRoute(slice),
                                                       prioRoute(slice),
                                                       bookingRoute(slice),
                                                       overbookRoute(slice),
                                                       smallSlotRoute(slice),
                                                       memoryLimitRoute(slice),
                                                       repoRoute("add", slice::addRepo),
                                                       repoRoute("remove", slice::removeRepo)),
                               errors(),
                               ProtocolJson.mapper(),
                               mountMode);
    }

    static ErrorMapper errors() {
        return AdminRoutes::mapped;
    }

    private static HttpError mapped(Cause cause) {
        return cause instanceof OverbookOutOfRange
               ? HttpStatus.BAD_REQUEST.with(cause)
               : refusedByState(cause)
                 ? HttpStatus.CONFLICT.with(cause)
                 : ErrorMapper.defaultMapper().map(cause);
    }

    private static boolean refusedByState(Cause cause) {
        return cause instanceof HostTransitionRefused || cause instanceof TicketAlreadySealed || cause instanceof OverbookBelowFloor;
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

    private static Route<Acted> overbookRoute(Admin slice) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/hosts/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer("overbook"))
                                             .to((host, _) -> Promise.success(request -> slice.overbook(OverbookCommand.overbookCommand(host,
                                                                                                                                        queryOf(request,
                                                                                                                                                PERCENT),
                                                                                                                                        queryOf(request,
                                                                                                                                                JOBS),
                                                                                                                                        keyOf(request),
                                                                                                                                        queryOf(request,
                                                                                                                                                CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static Route<Acted> smallSlotRoute(Admin slice) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/hosts/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer("small-slot"))
                                             .to((host, _) -> Promise.success(request -> slice.smallSlot(SmallSlotCommand.smallSlotCommand(host,
                                                                                                                                           queryOf(request,
                                                                                                                                                   SET),
                                                                                                                                           keyOf(request),
                                                                                                                                           queryOf(request,
                                                                                                                                                   CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static Route<Acted> memoryLimitRoute(Admin slice) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/hosts/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer("memory-limit"))
                                             .to((host, _) -> Promise.success(request -> slice.memoryLimit(MemoryLimitCommand.memoryLimitCommand(host,
                                                                                                                                                 queryOf(request,
                                                                                                                                                         GIB),
                                                                                                                                                 keyOf(request),
                                                                                                                                                 queryOf(request,
                                                                                                                                                         CAUSE)))))
                                             .withSecurity(SecurityPolicy.roleRequired(ADMIN_ROLE))
                                             .asJson());
    }

    private static Route<Acted> repoRoute(String verb, Fn1<Promise<Acted>, RepoCommand> act) {
        return Route.withRequestContext(Route.<Handler<Acted>> post("/api/v1/admin/repos/" + verb)
                                             .to(_ -> Promise.success(request -> act.apply(RepoCommand.repoCommand(queryOf(request,
                                                                                                                           NAME),
                                                                                                                   queryOf(request,
                                                                                                                           URL),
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

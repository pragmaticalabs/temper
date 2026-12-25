package org.pragmatica.temper.v2.temperd.tickets;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.ContentCategory;
import org.pragmatica.http.ContentType;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.PathParameter;
import org.pragmatica.http.routing.QueryParameter;
import org.pragmatica.http.routing.RequestContext;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsFleet;
import org.pragmatica.temper.v2.controller.ControllerError.BudgetExceedsHost;
import org.pragmatica.temper.v2.controller.ControllerError.HostCannotRunKind;
import org.pragmatica.temper.v2.controller.ControllerError.LaneMismatch;
import org.pragmatica.temper.v2.controller.ControllerError.HostLacksRepository;
import org.pragmatica.temper.v2.controller.ControllerError.NoHostHoldsRepository;
import org.pragmatica.temper.v2.controller.ControllerError.NoHostRunsKind;
import org.pragmatica.temper.v2.controller.ControllerError.PinnedHostUnknown;
import org.pragmatica.temper.v2.controller.ControllerError.TicketAlreadySealed;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Refused;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.CancelCommand;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.ListQuery;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.LogQuery;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.LogServed;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.ReportsServed;
import org.pragmatica.temper.v2.temperd.tickets.Refusals.SubmitRefused;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.SubmitAnswer;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.SubmitCommand;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.TicketQuery;
import org.pragmatica.temper.v2.temperd.tickets.Tickets.TicketServed;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.BadRequest;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.MethodNotAllowed;
import org.pragmatica.temper.v2.temperd.tickets.TicketsError.NoSuchTicket;


/// The hand-written routes of the Tickets slice, registered through `META-INF/services` (the SPI Terra's generated routes use
/// too). Hand-written because a generated route cannot take a raw JSON body beside a path parameter (S3 recon). The pattern the
/// later routes copy: one [Route] per method, a role policy on each, [RouteSource#routeSource] over them.
/// Every answer is written with the protocol's one mapper ([ProtocolJson#mapper]: snake_case names, `Option` as the value or
/// absent), not the mapper the server hands in: the record, the verdict and the cause of a ticket are the protocol's own types,
/// and one wire form serves every reader.
/// The core's refusals keep their own types and get their status here: a cancel of a sealed ticket, or naming another lane than the ticket's, is `409`.
public record TicketsRoutes() implements SliceRouterFactory<Tickets> {
    static final String SUBMIT_ROLE = "submit";
    /// The log is sent as text, the way the archive's `log` member holds it.
    static final ContentType TEXT = ContentType.contentType("text/plain", ContentCategory.TEXT);

    @Override
    public Class<Tickets> sliceType() {
        return Tickets.class;
    }

    @Override
    public int routeSecurityContract() {
        return SliceRouterFactory.ROUTE_SECURITY_CONTRACT;
    }

    @Override
    public SliceRouter create(Tickets slice) {
        return create(slice, ProtocolJson.mapper());
    }

    @Override
    public SliceRouter create(Tickets slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(Tickets slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return FaultLog.router(RouteSource.routeSource(submitRoute(slice),
                                                       ticketRoute(slice),
                                                       listRoute(slice),
                                                       cancelRoute(slice),
                                                       logRoute(slice),
                                                       reportsRoute(slice),
                                                       refusedRoute()),
                               errors(),
                               ProtocolJson.mapper(),
                               mountMode);
    }

    /// A core refusal of a submit is `422` (the request parsed, the fleet or the spec says no), a spec that does not parse is `400`.
    static ErrorMapper errors() {
        return cause -> switch (cause) {
            case TicketAlreadySealed _, LaneMismatch _ -> HttpStatus.CONFLICT.with(cause);
            case BudgetExceedsFleet _, BudgetExceedsHost _, PinnedHostUnknown _, NoHostRunsKind _, HostCannotRunKind _, NoHostHoldsRepository _, HostLacksRepository _, Refused _, SubmitRefused _ -> HttpStatus.UNPROCESSABLE_ENTITY.with(cause);
            case Malformed _ -> HttpStatus.BAD_REQUEST.with(cause);
            case TicketLogError error -> error.status().with(cause);
            default -> ErrorMapper.defaultMapper().map(cause);
        };
    }

    /// The body is read as raw bytes and parsed by the protocol's codec inside the slice, like every route of the slice that takes JSON.
    private static Route<SubmitAnswer> submitRoute(Tickets slice) {
        return Route.<SubmitAnswer> post("/api/v1/tickets")
                    .to(request -> submitting(slice, request))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .asJson();
    }

    private static Route<TicketServed> ticketRoute(Tickets slice) {
        return Route.<TicketServed> get("/api/v1/tickets/")
                    .withPath(PathParameter.aString())
                    .to(raw -> lookup(slice, raw))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .asJson();
    }

    private static Route<List<TicketServed>> listRoute(Tickets slice) {
        return Route.<List<TicketServed>> get("/api/v1/tickets")
                    .withQuery(QueryParameter.aString("lane"),
                               QueryParameter.aString("host"),
                               QueryParameter.aString("state"),
                               QueryParameter.aString("since"))
                    .to((lane, host, state, since) -> listing(slice, lane, host, state, since))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .asJson();
    }

    private static Route<TicketServed> cancelRoute(Tickets slice) {
        return Route.<TicketServed> post("/api/v1/tickets/")
                    .withPath(PathParameter.aString(),
                              PathParameter.spacer("cancel"))
                    .withQuery(QueryParameter.aString("lane"))
                    .to((raw, _, lane) -> cancelling(slice, raw, lane))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .asJson();
    }

    /// `GET /api/v1/tickets/{id}/log` (delta-log-laneclose 1.3): the `log` member of the ticket's archive, or the answer of the table
    /// that names why there is none; the answers other than the log are [TicketLogError]s, which carry their own status.
    private static Route<String> logRoute(Tickets slice) {
        return Route.<String> get("/api/v1/tickets/")
                    .withPath(PathParameter.aString(),
                              PathParameter.spacer("log"))
                    .to((raw, _) -> logging(slice, raw))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .as(TEXT);
    }

    /// #583: the test reports of the ticket's archive, the failing ones first, with the output of each class: what a cut log no longer shows.
    private static Route<String> reportsRoute(Tickets slice) {
        return Route.<String> get("/api/v1/tickets/")
                    .withPath(PathParameter.aString(),
                              PathParameter.spacer("reports"))
                    .to((raw, _) -> reporting(slice, raw))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .as(TEXT);
    }

    /// The router reads `POST /api/v1/tickets/<id>` as the submit route (it matches the base `/api/v1/tickets/` whatever follows);
    /// this route of the same base and the arity of one answers it `405`, so a request to rewrite a ticket is refused, not served.
    private static Route<TicketServed> refusedRoute() {
        return Route.<TicketServed> post("/api/v1/tickets/")
                    .withPath(PathParameter.aString())
                    .to(TicketsRoutes::refused)
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .asJson();
    }

    private static Promise<TicketServed> refused(String raw) {
        return MethodNotAllowed.methodNotAllowed(raw).promise();
    }

    private static Promise<SubmitAnswer> submitting(Tickets slice, RequestContext request) {
        return SubmitCommand.parse(new String(request.body(),
                                              StandardCharsets.UTF_8))
                            .async()
                            .flatMap(slice::submit);
    }

    private static Promise<TicketServed> lookup(Tickets slice, String raw) {
        return TicketId.ticketId(raw)
                       .async()
                       .flatMap(id -> found(slice, id));
    }

    private static Promise<TicketServed> found(Tickets slice, TicketId id) {
        return slice.ticket(TicketQuery.ticketQuery(id))
                    .flatMap(row -> row.async(NoSuchTicket.noSuchTicket(id)));
    }

    private static Promise<String> logging(Tickets slice, String raw) {
        return TicketId.ticketId(raw)
                       .async()
                       .flatMap(id -> slice.log(LogQuery.logQuery(id)))
                       .map(LogServed::log);
    }

    private static Promise<String> reporting(Tickets slice, String raw) {
        return TicketId.ticketId(raw)
                       .async()
                       .flatMap(id -> slice.reports(LogQuery.logQuery(id)))
                       .map(ReportsServed::reports);
    }

    private static Promise<List<TicketServed>> listing(Tickets slice,
                                                       Option<String> lane,
                                                       Option<String> host,
                                                       Option<String> state,
                                                       Option<String> since) {
        return ListQuery.parse(lane, host, state, since)
                        .async()
                        .flatMap(slice::list);
    }

    /// MARKED GUESS: the lane the cancel names travels as the query parameter `lane` of `POST /api/v1/tickets/{id}/cancel?lane=L`
    /// (C-S3-CANCEL fixes the lane compare, not its place on the wire); an absent or empty lane is a `400`, the slice never cancels without a named lane.
    private static Promise<TicketServed> cancelling(Tickets slice, String raw, Option<String> lane) {
        return TicketId.ticketId(raw)
                       .async()
                       .flatMap(id -> cancelledBy(slice, id, lane));
    }

    private static Promise<TicketServed> cancelledBy(Tickets slice, TicketId id, Option<String> lane) {
        return named(lane).async()
                    .flatMap(named -> slice.cancel(CancelCommand.cancelCommand(id, named)));
    }

    private static Result<String> named(Option<String> lane) {
        return lane.toResult(BadRequest.badRequest("lane", "missing"))
                   .flatMap(raw -> Verify.ensure(raw,
                                                 Verify.Is::present,
                                                 BadRequest.badRequest("lane", "empty")));
    }
}

package org.pragmatica.temper.v2.temperd;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.PathParameter;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.temperd.Tickets.TicketQuery;
import org.pragmatica.temper.v2.temperd.Tickets.TicketView;


/// The hand-written routes of the Tickets slice, registered through `META-INF/services` (the SPI Terra's generated routes use
/// too). Hand-written because a generated route cannot take a raw JSON body beside a path parameter (S3 recon). The pattern the
/// later routes copy: one [Route] per method, a role policy on each, [RouteSource#routeSource] over them.
public record TicketsRoutes() implements SliceRouterFactory<Tickets> {
    static final String SUBMIT_ROLE = "submit";

    /// The 404 of a ticket id no row has: the id stays a component of the cause.
    record NoSuchTicket(TicketId id) implements HttpError {
        static NoSuchTicket noSuchTicket(TicketId id) {
            return new NoSuchTicket(id);
        }

        @Override
        public HttpStatus status() {
            return HttpStatus.NOT_FOUND;
        }

        @Override
        public String message() {
            return "No ticket " + id.value();
        }
    }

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
        return create(slice, JsonMapper.defaultJsonMapper());
    }

    @Override
    public SliceRouter create(Tickets slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(Tickets slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return SliceRouter.sliceRouter(RouteSource.routeSource(ticketRoute(slice)),
                                       ErrorMapper.defaultMapper(),
                                       jsonMapper,
                                       mountMode);
    }

    private static Route<TicketView> ticketRoute(Tickets slice) {
        return Route.<TicketView> get("/api/v1/tickets/")
                    .withPath(PathParameter.aString())
                    .to(raw -> lookup(slice, raw))
                    .withSecurity(SecurityPolicy.roleRequired(SUBMIT_ROLE))
                    .asJson();
    }

    private static Promise<TicketView> lookup(Tickets slice, String raw) {
        return TicketId.ticketId(raw)
                       .async()
                       .flatMap(id -> found(slice, id));
    }

    private static Promise<TicketView> found(Tickets slice, TicketId id) {
        return slice.ticket(TicketQuery.ticketQuery(id))
                    .flatMap(row -> row.async(NoSuchTicket.noSuchTicket(id)));
    }
}

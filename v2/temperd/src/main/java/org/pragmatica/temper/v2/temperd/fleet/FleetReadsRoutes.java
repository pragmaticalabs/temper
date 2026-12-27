package org.pragmatica.temper.v2.temperd.fleet;

import java.util.List;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;
import org.pragmatica.temper.v2.temperd.fault.FaultLog;
import org.pragmatica.temper.v2.temperd.fleet.FleetReads.AlarmServed;
import org.pragmatica.temper.v2.temperd.fleet.FleetReads.HostServed;


/// The hand-written routes of the Fleet reads, in the pattern of the Tickets slice's: one [Route] per method with a role policy,
/// registered through `META-INF/services`, answers written with the protocol's one mapper. MARKED GUESS: a route takes one
/// role, so the reads are `submit` and the admin key carries the `submit` role too (design 11.1 names "submit or admin").
public record FleetReadsRoutes() implements SliceRouterFactory<FleetReads> {
    static final String READ_ROLE = "submit";

    @Override
    public Class<FleetReads> sliceType() {
        return FleetReads.class;
    }

    @Override
    public int routeSecurityContract() {
        return SliceRouterFactory.ROUTE_SECURITY_CONTRACT;
    }

    @Override
    public SliceRouter create(FleetReads slice) {
        return create(slice, ProtocolJson.mapper());
    }

    @Override
    public SliceRouter create(FleetReads slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(FleetReads slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return FaultLog.router(RouteSource.routeSource(hostsRoute(slice), alarmsRoute(slice), reposRoute(slice)),
                               ErrorMapper.defaultMapper(),
                               ProtocolJson.mapper(),
                               mountMode);
    }

    private static Route<List<HostServed>> hostsRoute(FleetReads slice) {
        return Route.<List<HostServed>> get("/api/v1/hosts")
                    .to(_ -> slice.hosts())
                    .withSecurity(SecurityPolicy.roleRequired(READ_ROLE))
                    .asJson();
    }

    private static Route<List<AlarmServed>> alarmsRoute(FleetReads slice) {
        return Route.<List<AlarmServed>> get("/api/v1/alarms")
                    .to(_ -> slice.alarms())
                    .withSecurity(SecurityPolicy.roleRequired(READ_ROLE))
                    .asJson();
    }

    private static Route<List<Repo>> reposRoute(FleetReads slice) {
        return Route.<List<Repo>> get("/api/v1/repos")
                    .to(_ -> slice.repos())
                    .withSecurity(SecurityPolicy.roleRequired(READ_ROLE))
                    .asJson();
    }
}

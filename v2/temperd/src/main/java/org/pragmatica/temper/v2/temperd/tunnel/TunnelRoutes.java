package org.pragmatica.temper.v2.temperd.tunnel;

import java.nio.charset.StandardCharsets;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.aether.http.adapter.SliceRouterFactory;
import org.pragmatica.aether.http.handler.security.SecurityPolicy;
import org.pragmatica.http.HttpError;
import org.pragmatica.http.HttpStatus;
import org.pragmatica.http.routing.Handler;
import org.pragmatica.http.routing.PathParameter;
import org.pragmatica.http.routing.Route;
import org.pragmatica.http.routing.RouteMountMode;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Promise;
import org.pragmatica.temper.v2.controller.ControllerError.TunnelEventRefused;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.temperd.tunnel.Tunnel.Posted;
import org.pragmatica.temper.v2.temperd.tunnel.Tunnel.TunnelPost;


/// The hand-written route of the Tunnel slice, registered through `META-INF/services` (the pattern of
/// [org.pragmatica.temper.v2.temperd.admin.AdminRoutes]): `POST /api/v1/hosts/{h}/tunnel`, role `tunnel`. MARKED GUESS: the design
/// fixes the path, the role and the two values (`starting`, `down(<result>)`), not the body's form; the body is the event as plain
/// text, so the unit's `curl --data` carries `$SERVICE_RESULT` with no JSON quoting. The answer is the stored event and its time as
/// JSON. A body that is no tunnel event (`up` among them) is `400`, a host with no row `404`; either writes nothing.
public record TunnelRoutes() implements SliceRouterFactory<Tunnel> {
    static final String TUNNEL_ROLE = "tunnel";

    @Override
    public Class<Tunnel> sliceType() {
        return Tunnel.class;
    }

    @Override
    public int routeSecurityContract() {
        return SliceRouterFactory.ROUTE_SECURITY_CONTRACT;
    }

    @Override
    public SliceRouter create(Tunnel slice) {
        return create(slice, ProtocolJson.mapper());
    }

    @Override
    public SliceRouter create(Tunnel slice, JsonMapper jsonMapper) {
        return create(slice, jsonMapper, RouteMountMode.pathMode());
    }

    @Override
    public SliceRouter create(Tunnel slice, JsonMapper jsonMapper, RouteMountMode mountMode) {
        return SliceRouter.sliceRouter(RouteSource.routeSource(tunnelRoute(slice)),
                                       errors(),
                                       ProtocolJson.mapper(),
                                       mountMode);
    }

    static ErrorMapper errors() {
        return TunnelRoutes::mapped;
    }

    private static HttpError mapped(Cause cause) {
        return cause instanceof TunnelEventRefused
               ? HttpStatus.BAD_REQUEST.with(cause)
               : ErrorMapper.defaultMapper().map(cause);
    }

    private static Route<Posted> tunnelRoute(Tunnel slice) {
        return Route.withRequestContext(Route.<Handler<Posted>> post("/api/v1/hosts/")
                                             .withPath(PathParameter.aString(),
                                                       PathParameter.spacer("tunnel"))
                                             .to((host, _) -> Promise.success(request -> slice.post(TunnelPost.tunnelPost(host,
                                                                                                                          new String(request.body(),
                                                                                                                                     StandardCharsets.UTF_8)))))
                                             .withSecurity(SecurityPolicy.roleRequired(TUNNEL_ROLE))
                                             .asJson());
    }
}

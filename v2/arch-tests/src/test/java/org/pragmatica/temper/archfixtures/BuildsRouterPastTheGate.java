package org.pragmatica.temper.archfixtures;

import org.pragmatica.aether.http.adapter.ErrorMapper;
import org.pragmatica.aether.http.adapter.SliceRouter;
import org.pragmatica.http.routing.RouteSource;
import org.pragmatica.json.JsonMapper;

/// Failure input: a route that builds its own router, so its 500 answers are built where no log line is written.
public final class BuildsRouterPastTheGate {
    public SliceRouter router(RouteSource routes, JsonMapper mapper) {
        return SliceRouter.sliceRouter(routes, ErrorMapper.defaultMapper(), mapper);
    }
}

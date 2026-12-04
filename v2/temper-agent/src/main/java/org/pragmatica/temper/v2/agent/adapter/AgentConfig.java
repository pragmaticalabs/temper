package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.ConfigError;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.protocol.check.Components;


/// What the agent starts with: the controller's address, the key, the host's name and, for the kill matrix only, a selected fault
/// point. The controller is on this host (bigboy's own `127.0.0.1:8443`, or the tunnel's remote listener on a cloud host,
/// design 5.3) unless the start is configured otherwise, and then only over https: the key does not cross a network in the clear.
/// Pinning the controller's certificate by its SHA-256 (design 5.1 Auth) is not built; a remote https controller is therefore
/// a configuration the owner chooses, not a default.
public record AgentConfig(URI controller, AgentKey key, String host, Option<FaultPoint> fault) {
    public static final String DEFAULT_CONTROLLER = "http://127.0.0.1:8443";
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "[::1]");

    public enum Remote {
        LOOPBACK_ONLY,
        ALLOWED
    }

    public AgentConfig(URI controller, AgentKey key, String host, Option<FaultPoint> fault) {
        this.controller = controller;
        this.key = key;
        this.host = host;
        this.fault = fault;
        Components.nonNull(this);
    }

    public static Result<AgentConfig> agentConfig(URI controller,
                                                  Remote remote,
                                                  AgentKey key,
                                                  String host,
                                                  Option<FaultPoint> fault) {
        return Result.all(location(controller, remote),
                          Verify.ensure(host, Verify.Is::present, ConfigError.General.MISSING_HOST))
                     .map((url, name) -> new AgentConfig(url,
                                                         key,
                                                         name.trim(),
                                                         fault));
    }

    private static Result<URI> location(URI controller, Remote remote) {
        return Verify.ensure(controller, AgentConfig::isHttpWithHost, ConfigError.General.NOT_HTTP)
                     .flatMap(url -> Verify.ensure(url,
                                                   AgentConfig::hasNoCredentials,
                                                   ConfigError.General.CREDENTIALS_IN_URL))
                     .flatMap(url -> reachable(url, remote));
    }

    private static Result<URI> reachable(URI url, Remote remote) {
        return LOOPBACK.contains(url.getHost()) || remote == Remote.ALLOWED && isHttps(url)
               ? Result.success(url)
               : refusal(url, remote).result();
    }

    private static ConfigError refusal(URI url, Remote remote) {
        return remote == Remote.ALLOWED
               ? ConfigError.RemoteNeedsTls.remoteNeedsTls(url.getHost())
               : ConfigError.RemoteNotAllowed.remoteNotAllowed(url.getHost());
    }

    private static boolean isHttpWithHost(URI url) {
        return Option.option(url.getHost()).isPresent() && (isHttps(url) || "http".equalsIgnoreCase(url.getScheme()));
    }

    private static boolean isHttps(URI url) {
        return "https".equalsIgnoreCase(url.getScheme());
    }

    private static boolean hasNoCredentials(URI url) {
        return Option.option(url.getUserInfo()).isEmpty();
    }
}

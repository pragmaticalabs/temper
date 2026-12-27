package org.pragmatica.temper.v2.agent.adapter;

import java.net.URI;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.ConfigError;
import org.pragmatica.temper.v2.agent.entry.FaultPoint;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.link.ControllerLink;


/// What the agent starts with: the link to the controller (its rules are `ControllerLink`'s), the key, the host's name and, for the kill
/// matrix only, a selected fault point.
public record AgentConfig(ControllerLink link, AgentKey key, String host, Option<FaultPoint> fault) {
    public static final String DEFAULT_CONTROLLER = "http://127.0.0.1:8443";

    public AgentConfig(ControllerLink link, AgentKey key, String host, Option<FaultPoint> fault) {
        this.link = link;
        this.key = key;
        this.host = host;
        this.fault = fault;
        Components.nonNull(this);
    }

    public static Result<AgentConfig> agentConfig(ControllerLink link,
                                                  AgentKey key,
                                                  String host,
                                                  Option<FaultPoint> fault) {
        return Verify.ensure(host, Verify.Is::present, ConfigError.General.MISSING_HOST).map(name -> new AgentConfig(link,
                                                                                                                     key,
                                                                                                                     name.trim(),
                                                                                                                     fault));
    }

    public URI controller() {
        return link.url();
    }
}

package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The agent's Terra API key (design 5.1 Auth). The value leaves the type in one place, the request header; its text form is
/// redacted, so a log line, an exception or a debugger's `toString` cannot carry it.
public record AgentKey(String value) {
    public AgentKey(String value) {
        this.value = value;
        Components.nonNull(this);
    }

    public static Result<AgentKey> agentKey(String raw) {
        return Verify.ensure(raw, Verify.Is::present, ConfigError.General.MISSING_KEY)
                     .map(String::trim)
                     .map(AgentKey::new);
    }

    @Override
    public String toString() {
        return "AgentKey[redacted]";
    }
}

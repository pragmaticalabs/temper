package org.pragmatica.temper.v2.controller;

/// The cause of `RUNNING(host-silent: <cause>)` (IB5, §5.3).
public enum SilenceCause {
    TUNNEL_DOWN("tunnel-down"),
    AGENT_SILENT("agent-silent");
    private final String text;

    SilenceCause(String text) {
        this.text = text;
    }

    public String text() {
        return text;
    }
}

package org.pragmatica.temper.v2.agent.guard;

import org.pragmatica.temper.v2.protocol.wire.WireName;


/// The local alarms the agent's guards raise, spelled as the design's alarm list (D1329-1331).
public enum Alarm implements WireName {
    ARC_UNCAPPED("arc-uncapped"),
    RESERVE_LOW("reserve-low");
    private final String text;
    Alarm(String text) {
        this.text = text;
    }
    @Override
    public String text() {
        return text;
    }
}

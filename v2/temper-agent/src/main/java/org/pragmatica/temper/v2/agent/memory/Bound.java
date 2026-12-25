package org.pragmatica.temper.v2.agent.memory;

/// The bound that refused an offer on an overbooked host (O-1224), as the agent's journal names it.
public enum Bound {
    H("H"),
    PERCENT("percent of H"),
    MEMORY("memory really free"),
    LOAD("load"),
    LOAD_ABOVE_H("load above H"),
    PACE("one job per 2 minutes above H");
    private final String text;
    Bound(String text) {
        this.text = text;
    }
    public String text() {
        return text;
    }
}

package org.pragmatica.temper.v2.agent.memory;

/// The bound that refused an offer on an overbooked host (O-1224) or in the small slot (temper#624), as the agent's journal names it.
public enum Bound {
    H("H"),
    PERCENT("percent of H"),
    MEMORY("memory really free"),
    LOAD("load"),
    LOAD_ABOVE_H("load above H"),
    PACE("one job per 2 minutes above H"),
    /// temper#624: the small slot's own refusals.
    SLOT_OFF("slot switched off"),
    SLOT_SIZE("slot size"),
    SLOT_EXCLUSIVE("exclusive: the slot takes no exclusive job"),
    SLOT_LOAD("load for the slot"),
    SLOT_PACE("one job per 2 minutes for the slot");
    private final String text;
    Bound(String text) {
        this.text = text;
    }
    public String text() {
        return text;
    }
}

package org.pragmatica.temper.v2.agent.source;

/// What the source check of a prepared workspace showed (G17: the agent's own mirror of the record's source check).
public enum SourceOutcome {
    OK("ok"),
    HEAD_MISMATCH("head-mismatch"),
    DIRTY("dirty");
    private final String wire;
    SourceOutcome(String wire) {
        this.wire = wire;
    }
    public String wire() {
        return wire;
    }
}

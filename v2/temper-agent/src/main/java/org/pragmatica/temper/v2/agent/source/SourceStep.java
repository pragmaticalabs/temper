package org.pragmatica.temper.v2.agent.source;

/// One step of the job's source phase, in the spelling job.sh traces it with.
public enum SourceStep {
    FETCH("fetch"),
    UNBUNDLE("unbundle"),
    WORKTREE("worktree"),
    VERIFY("verify"),
    CONFIG_CHECK("config-check"),
    GATE("gate"),
    RUN("run"),
    STATUS("status");
    private final String wire;
    SourceStep(String wire) {
        this.wire = wire;
    }
    public String wire() {
        return wire;
    }
}

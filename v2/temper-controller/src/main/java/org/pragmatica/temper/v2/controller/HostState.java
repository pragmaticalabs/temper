package org.pragmatica.temper.v2.controller;

/// The host's lifecycle (§3.2). `STALE` is not a state: it is derived on read (IB5, `HostSilence`).
public enum HostState {
    NEW,
    ACTIVE,
    DRAINING,
    RETIRED;

    /// A state whose epoch is live: the host polls and its tickets run.
    public boolean live() {
        return this == ACTIVE || this == DRAINING;
    }
}

package org.pragmatica.temper.v2.protocol.wait;

/// How a wait ended (§10.3): every subject terminal, the deadline, or one of `UNREACH`, `ORPHANED`, `PROTOCOL`, `USAGE` (a missing
/// route) and `AUTH` (a refused key), which end it at once.
public enum WaitEnd {
    ALL_TERMINAL,
    DEADLINE,
    UNREACH,
    ORPHANED,
    PROTOCOL,
    USAGE,
    AUTH
}

package org.pragmatica.temper.v2.protocol.wait;

/// How a wait ended (§10.3): every subject terminal, the deadline, an `UNREACH`, an `ORPHANED` or a `PROTOCOL` (the last three end it at once).
public enum WaitEnd {
    ALL_TERMINAL,
    DEADLINE,
    UNREACH,
    ORPHANED,
    PROTOCOL
}

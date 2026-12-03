package org.pragmatica.temper.v2.protocol.wait;

/// How a wait ended (§10.3): every subject terminal, the deadline, an `UNREACH` or an `ORPHANED` (the last two end it at once).
public enum WaitEnd {
    ALL_TERMINAL,
    DEADLINE,
    UNREACH,
    ORPHANED
}

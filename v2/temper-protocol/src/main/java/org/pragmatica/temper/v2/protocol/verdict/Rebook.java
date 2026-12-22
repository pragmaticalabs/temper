package org.pragmatica.temper.v2.protocol.verdict;

/// What the controller does with a ticket that sealed with an infrastructure cause (#538, C-T538): `NO` seals it final; `ONCE` re-books it once, preferring
/// another host; `OTHER_HOST` re-books it once and never onto the host it ran on (a full disk is the host's, not the ticket's).
public enum Rebook {
    NO,
    ONCE,
    OTHER_HOST
}

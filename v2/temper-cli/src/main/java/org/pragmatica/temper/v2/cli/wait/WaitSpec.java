package org.pragmatica.temper.v2.cli.wait;

import java.time.Duration;
import java.util.List;


/// What a wait was asked: the tickets, how long it may last and how many consecutive failed reads of one ticket end it (`UNREACH`).
public record WaitSpec(List<String> ticketIds, Duration deadline, int unreachLimit) {
    public static final int DEFAULT_UNREACH = 5;

    public static WaitSpec waitSpec(List<String> ticketIds, Duration deadline, int unreachLimit) {
        return new WaitSpec(List.copyOf(ticketIds), deadline, unreachLimit);
    }
}

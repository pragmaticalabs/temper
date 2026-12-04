package org.pragmatica.temper.v2.cli.wait;

import java.util.List;

import org.pragmatica.lang.Result;

/// What the wait reads from the controller; a failure is a `ReadFailure`. The alarms read serves the ids of the open alarms.
public interface Reads {
    Result<TicketReading> ticket(String ticketId);

    Result<List<String>> alarms();
}

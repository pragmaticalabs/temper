package org.pragmatica.temper.v2.cli.adapter;

import java.time.Duration;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.pragmatica.lang.Option.none;


/// The CLI's one wire client (STUB, red first): the controller's routes over `java.net.http` with the key in `X-API-Key`.
public record ControllerClient(String baseUrl, String key, Duration timeout) implements Reads {
    public static ControllerClient controllerClient(String baseUrl, String key, Duration timeout) {
        return new ControllerClient(baseUrl, key, timeout);
    }

    @Override
    public Result<TicketReading> ticket(String ticketId) {
        return ReadFailure.Unreachable.unreachable("stub").result();
    }

    @Override
    public Result<List<String>> alarms() {
        return ReadFailure.Unreachable.unreachable("stub").result();
    }

    public <T> Result<Answered<T>> answered(Result<T> body) {
        return body.map(value -> Answered.answered(value, none()));
    }
}

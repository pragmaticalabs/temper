package org.pragmatica.temper.v2.cli;

import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes.CompositeCause;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;


/// A run the CLI refuses before or instead of asking the controller, with the exit code it ends on (§10.2: 30 usage, 31 auth).
public record Refusal(int code, String message) implements Cause {
    public static Refusal usage(String message) {
        return new Refusal(ExitCodes.USAGE, message);
    }

    /// One usage refusal for everything a check of several parts found: a line each, without the composite's own framing.
    public static Cause together(Cause cause) {
        return usage(leaves(cause).map(Cause::message).collect(Collectors.joining("\n")));
    }

    private static Stream<Cause> leaves(Cause cause) {
        return cause instanceof CompositeCause composite
               ? composite.stream()
                          .flatMap(Refusal::leaves)
               : Stream.of(cause);
    }

    public static Refusal auth(String message) {
        return new Refusal(ExitCodes.AUTH, message);
    }

    /// A ticket id that may go into a path: the protocol's ticket-id format (letters, digits, `.`, `_`, `-`, the first a letter
    /// or digit, 1-64 characters), so `.`, `..`, `/`, `?`, `#`, a space and `%` are refused as usage (30) before any request.
    public static Result<String> safeTicketId(String raw) {
        return TicketId.ticketId(raw)
                       .map(TicketId::text)
                       .mapError(_ -> usage("not a ticket id: " + raw
                                           + " (1-64 characters of letters, digits, '.', '_', '-', the first a letter or digit)"));
    }
}

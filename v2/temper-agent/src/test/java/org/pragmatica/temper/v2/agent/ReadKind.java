package org.pragmatica.temper.v2.agent;

import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;

/// How a drift read ended, by the `HostError` messages in its cause (a failed read of several inputs is a composite that lists
/// each member's message, so the kind is read from the text, never from the cause's class). `unreadable` means a "Cannot read"
/// member and no "No such host file" member; a read that succeeded is `read`.
final class ReadKind {
    private ReadKind() {}

    static String of(Result<?> result) {
        return result.fold(ReadKind::ofFailure, reading -> "read");
    }

    /// Whether the read failed with a `HostError.Absent` among its causes (a composite's members included): the answer a consumer
    /// may read as "not there, carry on". A drift read never ends so.
    static boolean endsAbsent(Result<?> result) {
        return result.fold(cause -> leaves(cause).anyMatch(HostError.Absent.class::isInstance), reading -> false);
    }

    /// The causes at the bottom of a failure: a composite lists its members, which may be composites themselves.
    private static Stream<Cause> leaves(Cause cause) {
        return cause.stream().flatMap(member -> member == cause
                                                ? Stream.of(member)
                                                : leaves(member));
    }

    /// The failure's whole message, or `read` for a read that succeeded.
    static String message(Result<?> result) {
        return result.fold(Cause::message, reading -> "read");
    }

    private static String ofFailure(Cause cause) {
        var message = cause.message();

        return message.contains("No such host file")
               ? "absent"
               : message.contains("Cannot read ")
                 ? "unreadable"
                 : "other: " + message;
    }
}

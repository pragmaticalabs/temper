package org.pragmatica.temper.v2.temperd;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;

/// The journal as a test reads it: what a request makes temperd write to stderr, which is the unit's journal under systemd. The
/// swap is process-wide, so the capturing test runs its one request inside `during` and nothing else writes meanwhile
/// (surefire runs a class's tests one after the other).
public final class Stderr {
    private Stderr() {}

    /// The lines written to stderr while `action` runs.
    public static List<String> during(Callable<?> action) throws Exception {
        var captured = new ByteArrayOutputStream();
        var previous = System.err;

        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            action.call();
        } finally {
            System.setErr(previous);
        }

        return captured.toString(StandardCharsets.UTF_8).lines().toList();
    }
}

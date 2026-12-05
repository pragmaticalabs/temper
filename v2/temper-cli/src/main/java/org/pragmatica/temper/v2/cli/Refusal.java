package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;


/// A run the CLI refuses before or instead of asking the controller, with the exit code it ends on (§10.2: 30 usage, 31 auth).
public record Refusal(int code, String message) implements Cause {
    public static Refusal usage(String message) {
        return new Refusal(ExitCodes.USAGE, message);
    }

    public static Refusal auth(String message) {
        return new Refusal(ExitCodes.AUTH, message);
    }
}

package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.temper.v2.protocol.check.Components;


/// What a finished command left: its exit status and its standard output (standard error is merged into it).
public record CommandOutput(int exit, String output) {
    public CommandOutput(int exit, String output) {
        this.exit = exit;
        this.output = output;
        Components.nonNull(this);
    }

    public static CommandOutput commandOutput(int exit, String output) {
        return new CommandOutput(exit, output);
    }
}

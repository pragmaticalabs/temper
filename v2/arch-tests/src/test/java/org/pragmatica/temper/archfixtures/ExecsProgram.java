package org.pragmatica.temper.archfixtures;

import java.io.IOException;

/// Failure input: execs `temper-terms` by its bare name through ProcessBuilder.
public final class ExecsProgram {
    public Process start() throws IOException {
        return new ProcessBuilder("temper-terms", "check").start();
    }
}

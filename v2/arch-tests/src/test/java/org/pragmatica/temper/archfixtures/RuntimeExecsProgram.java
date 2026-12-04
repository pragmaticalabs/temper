package org.pragmatica.temper.archfixtures;

import java.io.IOException;

/// Failure input: execs the program by its absolute path through Runtime.exec.
public final class RuntimeExecsProgram {
    public Process start() throws IOException {
        return Runtime.getRuntime().exec("/usr/local/lib/temper-gate/temper-terms check");
    }
}

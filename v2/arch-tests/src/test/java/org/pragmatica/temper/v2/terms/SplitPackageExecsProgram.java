package org.pragmatica.temper.v2.terms;

import java.io.IOException;

/// Failure input (fix round 1, item 14): a class of ANOTHER module that sits in the terms client's package and execs
/// `temper-terms` by its bare name. The gate must not exempt it by package name.
public final class SplitPackageExecsProgram {
    public Process start() throws IOException {
        return new ProcessBuilder("temper-terms", "check").start();
    }
}

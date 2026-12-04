package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/// Failure input (fix round 1, item 14): a class of ANOTHER module in the terms client's package that reads `/proc/meminfo`.
public final class SplitPackageReadsMeminfo {
    public String read() throws IOException {
        return Files.readString(Path.of("/proc/meminfo"));
    }
}

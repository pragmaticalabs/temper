package org.pragmatica.temper.archfixtures;

import java.nio.file.Path;

/// Failure input: names `/proc/meminfo` in a method body.
public final class ReadsMeminfo {
    public static Path path() {
        return Path.of("/proc/meminfo");
    }
}

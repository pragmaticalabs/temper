package org.pragmatica.temper.archfixtures;

import java.util.List;

/// Failure input: a second static field in the same class names `/proc/meminfo`, so the static initializer loads it twice.
public final class NamesMeminfoTwiceInInitializer {
    static final List<String> PATHS = List.of("/proc/meminfo");
    static final List<String> MORE_PATHS = List.of("/proc/meminfo");
}

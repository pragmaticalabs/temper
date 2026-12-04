package org.pragmatica.temper.archfixtures;

/// Failure input: a method that calls a reader of /proc/meminfo (it names no literal itself).
public final class CallsMeminfoReader {
    public static Object read() {
        return ReadsMeminfo.path();
    }
}

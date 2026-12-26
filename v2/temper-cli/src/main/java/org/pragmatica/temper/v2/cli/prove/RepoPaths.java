package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayDeque;

import org.pragmatica.lang.Option;


/// Repository paths: `/`-separated and relative to the root, whose directory is "".
public sealed interface RepoPaths {
    static String directory(String path) {
        return path.substring(0,
                              Math.max(path.lastIndexOf('/'), 0));
    }

    static String join(String directory, String child) {
        return directory.isEmpty()
               ? child
               : directory + "/" + child;
    }

    /// `relative` taken from `directory` with `.` and `..` applied; empty when it leaves the repository.
    static Option<String> resolve(String directory, String relative) {
        var parts = new ArrayDeque<String>();

        for (var part : join(directory, relative).split("/")) {
            if (part.equals("..")) {
                if (parts.pollLast() == null) {
                    return Option.none();
                }
            } else if (!part.isEmpty() && !part.equals(".")) {
                parts.addLast(part);
            }
        }

        return Option.some(String.join("/", parts));
    }

    record unused() implements RepoPaths {}
}

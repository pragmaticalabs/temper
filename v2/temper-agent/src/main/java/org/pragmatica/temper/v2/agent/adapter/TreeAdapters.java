package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostTree;

import static org.pragmatica.lang.Result.success;


/// The adapter boundary of the directory-listing seam.
public sealed interface TreeAdapters {
    static HostTree rootedTree(Path root) {
        return _ -> success(List.of());
    }

    record unused() implements TreeAdapters {}
}

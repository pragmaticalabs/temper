package org.pragmatica.temper.v2.cli.prove.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.prove.ProveFile;
import org.pragmatica.temper.v2.cli.prove.ProveFileReader;


public sealed interface ProveJson {
    static ProveFileReader proveJson() {
        return _ -> Result.success(ProveFile.empty());
    }

    record unused() implements ProveJson {}
}

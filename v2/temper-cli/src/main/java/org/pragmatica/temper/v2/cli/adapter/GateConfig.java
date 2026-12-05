package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.gate.Gateway;


/// STUB (red): the gateway from the owner's home and environment is not wired yet.
public sealed interface GateConfig {
    static Result<Gateway> load(Path home, Map<String, String> env) {
        return org.pragmatica.lang.utils.Causes.cause("stub")
                                               .result();
    }

    record unused() implements GateConfig {}
}

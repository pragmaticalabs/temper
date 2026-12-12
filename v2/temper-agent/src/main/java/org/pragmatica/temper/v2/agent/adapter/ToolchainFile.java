package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.unit.Toolchain;


/// The job toolchain's one definition, `ops/v2/provision/toolchain` (#330), as the agent build packs it (the resource `toolchain` beside this class):
/// `JAVA_HOME` and `PATH` of every job unit, parsed by `Toolchain`. A jar without the resource is a broken build: the read fails the class's
/// initialisation (`unwrap`), never a guessed path. The one stream is read once at start-up and left to the class loader.
public sealed interface ToolchainFile {
    /// The `--setenv` assignments the unit carries.
    List<String> ENVIRONMENT = read().unwrap();

    private static Result<List<String>> read() {
        return Result.lift(Causes::fromThrowable,
                           () -> new String(ToolchainFile.class.getResourceAsStream("toolchain").readAllBytes(),
                                            StandardCharsets.UTF_8))
                     .flatMap(Toolchain::parse);
    }

    record unused() implements ToolchainFile {}
}

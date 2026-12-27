package org.pragmatica.temper.v2.agent.adapter;

import java.nio.charset.StandardCharsets;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The rootless `temper-docker`'s data root, defined ONCE in `ops/v2/provision/docker-root` (one line). The agent build packs that
/// file as the resource `docker-root` beside this class; `setup-builder` renders the unit's `--data-root` from the same file, so the
/// drift check and the provisioner cannot name two paths. A jar without the resource is a broken build: the read fails the
/// class's initialisation (`unwrap`), never a guessed path. The one stream is read once at start-up and left to the class loader.
public sealed interface DockerRoot {
    String PATH = read().unwrap();

    private static Result<String> read() {
        return Result.lift(Causes::fromThrowable,
                           () -> new String(DockerRoot.class.getResourceAsStream("docker-root").readAllBytes(),
                                            StandardCharsets.UTF_8))
                     .map(String::strip);
    }

    record unused() implements DockerRoot {}
}

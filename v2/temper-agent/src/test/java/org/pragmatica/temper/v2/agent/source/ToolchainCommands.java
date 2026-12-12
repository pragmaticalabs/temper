package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/// The command list of the ONE toolchain definition (`ops/v2/provision/toolchain`, #330): the line `provisioned C...` (installed by temper-provision) and the line `essential C...` (a
/// Debian essential package: the provisioner installs nothing for them). The tests drive job.sh's preflight from these lists, never from a list of their own.
final class ToolchainCommands {
    static final Path DEFINITION = Path.of("..", "..", "ops", "v2", "provision", "toolchain");

    private ToolchainCommands() {}

    static List<String> provisioned() throws IOException {
        return of("provisioned");
    }

    static List<String> essential() throws IOException {
        return of("essential");
    }

    /// Every command of the definition, provisioned first, in file order.
    static List<String> all() throws IOException {
        var all = new ArrayList<>(provisioned());

        all.addAll(essential());

        return all;
    }

    private static List<String> of(String kind) throws IOException {
        var found = new ArrayList<String>();

        for (var line : Files.readAllLines(DEFINITION)) {
            var parts = line.strip().split("\\s+");

            if (parts.length > 1 && parts[0].equals(kind)) {
                found.addAll(List.of(parts).subList(1, parts.length));
            }
        }

        return found;
    }
}

package org.pragmatica.temper.v2.cli.adapter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

/// Test HOMEs for the CLI (C-V2-KEY, #300): a temp directory with `.config/temper/controller` written in it, never the real
/// HOME. `environment` is the variables a test hands `Main.run` or `Wiring.environment`: `HOME` alone, no `TEMPER_*`.
final class ControllerFiles {
    private ControllerFiles() {}

    static Path fileIn(Path home) {
        return home.resolve(".config/temper/controller");
    }

    /// `content` at the controller file of `home`, with `mode` (`rw-------` and the like).
    static Path write(Path home, String content, String mode) {
        try {
            var file = fileIn(home);

            Files.createDirectories(file.getParent());
            Files.writeString(file, content);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(mode));

            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// A safe controller file (0600) naming `url` and `key`; the variables are `HOME` = `home`.
    static Map<String, String> environment(Path home, String url, String key) {
        write(home, "url=" + url + "\nkey=" + key + "\n", "rw-------");

        return Map.of("HOME", home.toString());
    }
}

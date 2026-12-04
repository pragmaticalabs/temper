package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;


/// The gate's data files as the repository carries them (`ops/v2/gate/rows/`), read from the module's working directory like the other
/// `ops/` tests do, and the list of rows the frozen stages name (derived from `host-steps.rows`).
final class GateData {
    static final Path ROWS_DIR = Path.of("..", "ops", "v2", "gate", "rows").toAbsolutePath().normalize();

    private GateData() {}

    static String read(String name) {
        try {
            return Files.readString(ROWS_DIR.resolve(name), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// The `stage row` lines the frozen stages name, derived from the frozen step table (`host-steps.rows`), not kept as a second file.
    static String stageRows() {
        return RowsLint.stageRowLines(read("host-steps.rows"));
    }

    static String md5(String name) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(Files.readAllBytes(ROWS_DIR.resolve(name))));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

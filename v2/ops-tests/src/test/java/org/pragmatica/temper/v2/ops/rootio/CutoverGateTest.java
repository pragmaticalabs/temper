package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/// C-ROOT-IO condition 4 for B6: the three cutover scripts are named in `ops/v2/gate-scripts.txt` (a script the list does not name is not
/// scanned) and the gate finds no site outside root-io in them: no direct read, write, mkdir, redirect or install of a host path, no root-io
/// call whose rc is dropped. Red until the scripts reach the host only through `lib/root-io`.
class CutoverGateTest {
    private static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();

    @Test
    void theCutoverScriptsAreListedForTheGate() throws IOException {
        var listed = Files.readAllLines(OPS.resolve("gate-scripts.txt")).stream().map(String::strip).toList();

        assertThat(listed).contains("cutover/v1-stop", "cutover/temper-rollback", "cutover/cutover-lib.sh");
    }

    @Test
    void theGateFindsNoSiteOutsideRootIoInTheCutoverScripts() throws IOException {
        var found = RootIoGate.scanOps(OPS);

        assertThat(found.stream().filter(f -> f.contains("cutover/")).toList()).as("sites outside root-io in ops/v2/cutover").isEmpty();
    }
}

package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V213A F7: the agent writes `<state>/out/<id>` (the unit's out directory, outside the workspace), so the host must provide `<state>/out/` where uid
/// `temper` can create entries; the register of REQUIRED host items (`ops/v2/gate/rows/required-host.tsv`, C-REQUIRED-HOST) names it, or a rehearsal on a
/// fresh host meets a refusal nobody listed.
class RequiredHostRowsTest {
    private static List<String> rows() throws IOException {
        return Files.readAllLines(Path.of("..", "..", "ops", "v2", "gate", "rows", "required-host.tsv")).stream().filter(line -> !line.startsWith("#")).toList();
    }

    @Test
    void theOutDirectoryOfTheTicketsIsARequiredHostRowCreatableByUidTemper() throws IOException {
        assertThat(rows()).anySatisfy(row -> {
            assertThat(row).startsWith("out <state>/out/");
            assertThat(row).contains("uid temper");
        });
    }
}

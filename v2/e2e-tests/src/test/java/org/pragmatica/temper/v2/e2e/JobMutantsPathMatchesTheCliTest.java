package org.pragmatica.temper.v2.e2e;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.cli.MutantsFile;

import static org.assertj.core.api.Assertions.assertThat;

/// #455 NIT: `job.sh` is a shell script and cannot import `MutantsFile.FIXED`, so it spells the definitions path once in the job file it hands the driver. This module sees both the script and the CLI's constant; the two
/// spellings are pinned equal here, so a path moved on the CLI side (where `temper mutate` checks the sha holds it) cannot leave the driver reading another file.
class JobMutantsPathMatchesTheCliTest {
    private static final Path JOB_SH = Path.of("..", "temper-agent", "src", "main", "sh", "job.sh");

    @Test
    void theJobFileNamesTheDefinitionsPathTheCliChecksAtSubmit() throws IOException {
        assertThat(Files.readString(JOB_SH)).contains("\"mutants\":\"" + MutantsFile.FIXED + "\"");
    }
}

package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #189 gate: the test report directories of a build are defined ONCE, as `BB_REPORT_DIRS` in `ops/bb/bb-queue-lib.sh`, and every bb
/// tool reads it. A second spelling of the report directory names (the launcher's included) anywhere under `ops/bb` (a tool's own exact-name glob, a set
/// literal, a comment that will drift) fails here, so a new tool cannot repeat the defect that dropped `surefire-reports-one-carrier`
/// from the fetch. The one exemption is the first line of `bb-queue-lib.sh` that starts `BB_REPORT_DIRS=`.
class BbReportDirsGateIT {
    private static final Pattern SPELLING = Pattern.compile("surefire-reports|failsafe-reports|bb-test-reports");
    private static final String DEFINITION_FILE = "bb-queue-lib.sh";
    private static final String DEFINITION_PREFIX = "BB_REPORT_DIRS=";

    @TempDir
    Path dir;

    /// `file:line` of every spelling of the names under `root`, the definition line exempt (the first one only).
    static List<String> offenders(Path root) throws IOException {
        var out = new ArrayList<String>();
        var exempted = false;

        try (Stream<Path> files = Files.walk(root)) {
            for (var f : files.filter(Files::isRegularFile).sorted().toList()) {
                var lines = Files.readAllLines(f, StandardCharsets.ISO_8859_1);

                for (var i = 0; i < lines.size(); i++) {
                    var line = lines.get(i);

                    if (!SPELLING.matcher(line).find()) {
                        continue;
                    }
                    if (!exempted && f.getFileName().toString().equals(DEFINITION_FILE) && line.startsWith(DEFINITION_PREFIX)) {
                        exempted = true;
                        continue;
                    }
                    out.add(root.relativize(f) + ":" + (i + 1));
                }
            }
        }
        return out;
    }

    /// The shipped tools: no spelling outside the definition. Mutation: any tool given back its own literal (bb-build, bb-result,
    /// bb-mutate, bb-tickets, bb-temper, a comment included) -> that file:line is listed, red.
    @Test
    void noBbToolSpellsTheReportDirectoryNames_outsideTheDefinition() throws Exception {
        assertThat(offenders(BbFixtures.OPS_BB)).as("a second spelling of the report directory names (read BB_REPORT_DIRS instead)").isEmpty();
    }

    /// The definition is there and names the three directories (the bb-test launcher's included: an accepted guess, #189).
    /// Mutation: the line deleted, or the launcher's directory dropped -> red.
    @Test
    void theDefinitionNamesThePluginsAndTheLaunchersDirectories() throws Exception {
        var lines = Files.readAllLines(BbFixtures.OPS_BB.resolve(DEFINITION_FILE)).stream().filter(l -> l.startsWith(DEFINITION_PREFIX)).toList();

        assertThat(lines).containsExactly("BB_REPORT_DIRS='surefire-reports* failsafe-reports* bb-test-reports'");
    }

    /// Failure input of the gate itself: a new tool with its own exact-name glob (the launcher's `bb-test-reports` included) is caught, and so is a second definition line, in the lib or in
    /// another file (a copy of the definition line in a tool is a second definition too).
    /// Mutation: the gate's exemption widened to every line of the lib, or to every file -> the planted line is not listed, red.
    @Test
    void aNewToolWithItsOwnExactNameGlob_isCaught() throws Exception {
        Files.copy(BbFixtures.OPS_BB.resolve(DEFINITION_FILE), dir.resolve(DEFINITION_FILE));
        Files.writeString(dir.resolve("bb-newtool"), "#!/bin/bash\nfind ./*/target/surefire-reports ./*/target/failsafe-reports -name 'TEST-*.xml'\n");
        Files.writeString(dir.resolve("bb-newpy"), "REPORT_DIRS = {'failsafe-reports'}\n");
        Files.writeString(dir.resolve("bb-copy"), "BB_REPORT_DIRS='surefire-reports*'\n");
        Files.writeString(dir.resolve("bb-newlauncher"), "#!/bin/bash\nmkdir -p m/target/bb-test-reports/$T\n");
        Files.writeString(dir.resolve(DEFINITION_FILE),
                          Files.readString(dir.resolve(DEFINITION_FILE)) + "BB_REPORT_DIRS='surefire-reports*'\n");

        assertThat(offenders(dir)).anyMatch(o -> o.equals("bb-newtool:2"))
                                  .anyMatch(o -> o.equals("bb-newpy:1"))
                                  .anyMatch(o -> o.equals("bb-copy:1"))
                                  .anyMatch(o -> o.equals("bb-newlauncher:2"))
                                  .anyMatch(o -> o.startsWith(DEFINITION_FILE + ":"))
                                  .hasSize(5);
    }

    /// The gate scans the shipped files: the real tools are present under the root it walks (a gate over an empty directory proves nothing).
    @Test
    void theGateWalksTheShippedTools() throws Exception {
        try (Stream<Path> files = Files.walk(BbFixtures.OPS_BB)) {
            var names = files.map(p -> p.getFileName().toString()).toList();

            assertThat(names).contains("bb-build", "bb-result", "bb-mutate", "bb-tickets", "bb-temper", DEFINITION_FILE);
        }
    }
}

package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SWITCH-R5 1: plan mode's guarantee holds only if EVERY root-io call of seed-host goes through rio() (which prepends --plan). Pins the source: root-io is named
/// in its definition and in rio() alone, and a subprocess is started in two places only, rio() and Ctx.exec (which plan mode refuses before it starts anything).
class SeedHostRootIoPinTest {
    @Test
    void rootIoIsNamedOnlyByItsDefinitionAndByRio() throws Exception {
        var lines = Files.readAllLines(SeedHostFixture.SCRIPT).stream().filter(l -> l.contains("ROOT_IO")).toList();

        assertThat(lines).as("<<ROOT_IO: the definition and rio(), nothing else>>").hasSize(2);
        assertThat(lines.get(0)).startsWith("ROOT_IO = ");
        assertThat(lines.get(1)).contains("subprocess.run([ROOT_IO] + ctx.rio_opts");
    }

    @Test
    void aSubprocessIsStartedOnlyByRioAndByCtxExec() throws Exception {
        var lines = Files.readAllLines(SeedHostFixture.SCRIPT).stream().filter(l -> l.contains("subprocess.") && !l.stripLeading().startsWith("#")).toList();

        assertThat(lines).as("<<subprocess: rio() and Ctx.exec>>").hasSize(2);
    }

    @Test
    void rioPrependsPlanWheneverTheContextIsInPlanMode() throws Exception {
        var text = Files.readString(SeedHostFixture.SCRIPT);

        assertThat(text).contains("self.rio_opts = ([\"--plan\"] if self.plan else [])");
    }
}

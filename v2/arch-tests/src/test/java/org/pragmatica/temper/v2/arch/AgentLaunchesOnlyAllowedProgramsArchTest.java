package org.pragmatica.temper.v2.arch;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S4H-GC-POM item 2, the enforcer: the agent process never runs source-supplied code, so every program it launches is in ONE allow table. A build tool (`mvn`) is not in it: the effective-POM step is the
/// confined unit's (`job.sh --phase run`), and the agent only reads the file it wrote. The table names what the agent launches today: temper's own `git` (always behind `env -i`), the user manager's `systemd-run` and
/// `systemctl` (behind `env XDG_RUNTIME_DIR=...`), and the read-only host probes `journalctl`, `getent`, `id`, `docker info` and `crontab -l`. [guess: `env`, `journalctl`, `getent`, `id`, `docker`, `crontab` are
/// beyond the ruling's list, which is `git`, `systemd-run`/`systemctl` and temper's own programs; each is a probe the agent has today, and the CTO can strike one with the call site it names.] The scan is
/// `ProgramHeads` (a tripwire on the places that name a program, not a proof); its own failure input is `ProgramHeadsTest`. The mutation driver (`agent.mutate`, its own program `MutateMain`) is outside the agent process.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2.agent", importOptions = ImportOption.DoNotIncludeTests.class)
class AgentLaunchesOnlyAllowedProgramsArchTest {
    static final Set<String> ALLOWED = Set.of("env", "git", "systemd-run", "systemctl", "journalctl", "getent", "id", "docker", "crontab");

    /// Classes whose constant tables are lists of WORDS that the scan reads as vector heads (a cgroup file's field names, the lifecycle phases, an archive's entry names): they launch nothing, and
    /// `theWordTables_launchNothing` pins that they depend on neither the command seam nor `ProcessBuilder`, so a launch added to one is red there. [guess: the scan cannot tell a word list from a vector]
    static final List<String> WORD_TABLES = List.of("org/pragmatica/temper/v2/agent/seam/Grammar", "org/pragmatica/temper/v2/agent/manifest/Selections", "org/pragmatica/temper/v2/agent/adapter/ArchiveTars");

    @ArchTest
    static void everyProgramTheAgentLaunches_isInTheAllowTable(JavaClasses classes) {
        assertThat(ProgramHeads.outside(ProgramHeads.of(classes).stream().filter(head -> !WORD_TABLES.contains(head.site().substring(0, head.site().indexOf('#')))).toList(), ALLOWED)).as("programs the agent names that are not in the allow table (an effective-POM `mvn` runs in the unit)").isEmpty();
    }

    /// Instrument check: the scan sees the launch sites. A scan that lost them would make the rule above vacuously green.
    @ArchTest
    static void theScan_seesTheProgramsTheAgentLaunchesToday(JavaClasses classes) {
        assertThat(ProgramHeads.of(classes).stream().map(ProgramHeads.Head::program).collect(Collectors.toSet())).contains("env", "systemctl", "systemd-run", "journalctl", "getent");
    }

    @ArchTest
    static void theWordTables_launchNothing(JavaClasses classes) {
        var launched = WORD_TABLES.stream().map(name -> classes.get(name.replace('/', '.')))
                                  .flatMap(table -> table.getDirectDependenciesFromSelf().stream().map(dependency -> table.getSimpleName() + " -> " + dependency.getTargetClass().getSimpleName()))
                                  .filter(edge -> edge.endsWith("-> CommandRunner") || edge.endsWith("-> ProcessBuilder"))
                                  .toList();

        assertThat(launched).as("a word table that reaches the command seam is a launcher: scan it, do not exempt it").isEmpty();
    }
}

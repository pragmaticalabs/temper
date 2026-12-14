package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.record.WindowKills;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/// #354 (CTO scope, C-348): a job's OOM, misread as a host OOM, must never take capacity from the other jobs. What `LOST(host-oom)` triggers today is DISPLAY only: `VerdictRules` derives it from the record on read,
/// `CauseTable` names the cause `oom`, `Reading` serves it and `ExitCodes` maps it to the wait outcome `LOST` (exit code 14). It requeues nothing, holds no host, raises no alarm and changes neither admission nor `H`:
/// no class of the controller, the daemon or the agent (the agent's window table, which produces the window, aside) reads any OOM window or OOM lost reason, and nothing but the controller's own `Ticket` (which writes the
/// verdicts of its own backstops) so much as names `Verdict.Lost`. The admission queue holds the `WAITING` and `OFFERED` rows only (`Admission.offers`), so a sealed ticket is no input to it. A new consumer of the
/// verdict goes red here and must say what it does with it.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2", importOptions = ImportOption.DoNotIncludeTests.class)
class OwnOomTakesNoCapacityArchTest {
    private static final String[] DECIDERS = {"org.pragmatica.temper.v2.controller..", "org.pragmatica.temper.v2.temperd..", "org.pragmatica.temper.v2.agent.."};

    @ArchTest
    static void noDeciderReadsAnOomWindowOutsideTheAgentsWindowTable(JavaClasses classes) {
        for (var window : new String[]{"HOST_OOM", "OOMD", "STANDING_OOM", "QUEUE_OOM", "DOCKER_RESTART"}) {
            noClasses().that().resideInAnyPackage(DECIDERS)
                       .and().resideOutsideOfPackage("org.pragmatica.temper.v2.agent.window..")
                       .should().accessField(WindowKills.class, window)
                       .check(classes);
        }
    }

    @ArchTest
    static void noDeciderReadsAnOomLostReason(JavaClasses classes) {
        for (var reason : new String[]{"HOST_OOM", "OOMD", "STANDING_OOM", "QUEUE_OOM"}) {
            noClasses().that().resideInAnyPackage(DECIDERS)
                       .should().accessField(LostReason.class, reason)
                       .check(classes);
        }
    }

    @ArchTest
    static void onlyTheControllersTicketNamesALostVerdict(JavaClasses classes) {
        noClasses().that().resideInAnyPackage(DECIDERS)
                   .and().doNotHaveFullyQualifiedName("org.pragmatica.temper.v2.controller.Ticket")
                   .should().dependOnClassesThat().haveFullyQualifiedName("org.pragmatica.temper.v2.protocol.verdict.Verdict$Lost")
                   .check(classes);
    }

    /// Instrument check: the scan sees what it guards. `Ticket` is the one class that names `Verdict.Lost`, and the agent's window table is the producer of the OOM windows.
    @ArchTest
    static void theScanSeesTheClassesItGuards(JavaClasses classes) {
        assertThat(classes.get("org.pragmatica.temper.v2.controller.Ticket").getDirectDependenciesFromSelf().stream().map(dependency -> dependency.getTargetClass().getName()))
            .contains("org.pragmatica.temper.v2.protocol.verdict.Verdict$Lost");
        assertThat(classes.get("org.pragmatica.temper.v2.agent.window.WindowTable").getFieldAccessesFromSelf().stream().map(access -> access.getTarget().getName()))
            .contains("HOST_OOM");
    }
}

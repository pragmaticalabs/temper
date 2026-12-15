package org.pragmatica.temper.v2.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/// The two window invariants of C-364, pinned as structure so a second path around them goes red.
///
/// I-W1 (order): the job's own `memory.events` is read by one place, the window package, as ONE snapshot the seal is handed. The seal's adapter (`RunWindow`) reads neither the copy file nor the live cgroup: a second reader
/// is a second timing.
///
/// I-W2 (scope): the cgroups `host-oom` is compared against are picked by ONE function, in `org.pragmatica.temper.v2.agent.window.ComparisonCgroups`, which refuses a cgroup that holds a job unit. `HostText.holdingGroup`
/// (the holder of the docker unit, which holds every job unit) is called by that class alone.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2", importOptions = ImportOption.DoNotIncludeTests.class)
class WindowInvariantsArchTest {
    private static final String WINDOW = "org.pragmatica.temper.v2.agent.window..";
    private static final String PICKER = "org.pragmatica.temper.v2.agent.window.ComparisonCgroups";

    @ArchTest
    static void onlyTheWindowPackageCallsTheLiveReadOfAJobCgroupsEvents(JavaClasses classes) {
        noClasses().that().resideOutsideOfPackage(WINDOW)
                   .should().callMethod("org.pragmatica.temper.v2.agent.window.WindowReader", "ownEvents", "java.util.List")
                   .because("I-W1: one snapshot of the job's own memory.events; the seal adapter does not read it again, live or otherwise")
                   .check(classes);
    }

    /// `UnitArgv.OWN_EVENTS` is a compile-time constant, inlined at its users, so a field-access rule on it cannot fail; the rule names the read itself: the seal adapter does not open the copy file.
    @ArchTest
    static void theSealAdapterDoesNotOpenTheUnitsCopyOfItsEventsItself(JavaClasses classes) {
        noClasses().that().haveFullyQualifiedName("org.pragmatica.temper.v2.agent.adapter.RunWindow")
                   .should().callMethod("org.pragmatica.lang.io.FileOps", "readBytes", "java.nio.file.Path")
                   .because("I-W1: the copy is read by the snapshot's one reader, in the window package, not by the seal adapter")
                   .check(classes);
    }

    @ArchTest
    static void onlyTheComparisonPickerNamesTheHolderOfTheDockerUnit(JavaClasses classes) {
        noClasses().that().doNotHaveFullyQualifiedName(PICKER)
                   .should().callMethod("org.pragmatica.temper.v2.agent.seam.HostText", "holdingGroup", "java.lang.String")
                   .because("I-W2: one function picks the comparison cgroups; a second picker is a second scope")
                   .check(classes);
    }

    /// Instrument check: the picker the rules above name exists and is the one that picks, so the rule is not green for want of a class.
    @ArchTest
    static void theComparisonPickerExistsAndPicksTheHolder(JavaClasses classes) {
        assertThat(classes.contain(PICKER)).as("the one picker of the comparison cgroups").isTrue();
        assertThat(classes.get(PICKER).getMethodCallsFromSelf().stream().map(call -> call.getTarget().getName())).contains("holdingGroup");
    }
}

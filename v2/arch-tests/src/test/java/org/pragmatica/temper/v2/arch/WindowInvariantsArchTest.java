package org.pragmatica.temper.v2.arch;

import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;


/// The window invariants of C-364, pinned as structure so a second path around them goes red. Positive form: each rule names the ONE place that does a thing and refuses every other.
///
/// I-W1 (order): at seal time ONLY `OwnSnapshot` reads the job's own cgroup files (the copy the unit made, or the iso slice live), as ONE snapshot the seal is handed. The seal's adapter (`RunWindow`) and every other class read
/// no `memory.events` counter at all: a second reader is a second timing.
///
/// I-W2 (scope): ONLY `ComparisonCgroups` produces the comparison set. The reader hands the counters on as `Picked`, a type only the picker can construct (private constructor), so a comparison root or sibling that skips
/// the picker does not compile; the sample's own constructor and factory are called by the reader alone (rule). `host-oom` never reads the global counter `V` (`WindowDeltas.vmstatOomKill`): it stays for `none` versus `other` (`WindowTable.nothingKilled`) alone.
@AnalyzeClasses(packages = "org.pragmatica.temper.v2", importOptions = ImportOption.DoNotIncludeTests.class)
class WindowInvariantsArchTest {
    private static final String WINDOW_PKG = "org.pragmatica.temper.v2.agent.window.";
    private static final String PICKER = WINDOW_PKG + "ComparisonCgroups";
    private static final String SAMPLE = WINDOW_PKG + "WindowSample";
    private static final String[] SAMPLE_PARAMS = {"org.pragmatica.temper.v2.protocol.time.UtcInstant", "long", WINDOW_PKG + "ComparisonCgroups$Picked", "long", WINDOW_PKG + "DockerMark", WINDOW_PKG + "ComparisonCgroups$Picked"};
    private static final String READERS = ".*\\.window\\.(OwnSnapshot|WindowReader|EventCounts)(\\$.*)?";
    private static final String EVENT_COUNTS = WINDOW_PKG + "EventCounts";
    private static final String HOST_PATH = "org.pragmatica.temper.v2.agent.seam.HostPath";

    private static final String WINDOW_DELTAS = "org.pragmatica.temper.v2.protocol.record.WindowDeltas";
    private static final String NOTHING_KILLED = WINDOW_PKG
                                               + "WindowTable.nothingKilled(org.pragmatica.temper.v2.protocol.record.WindowDeltas)";

    /// No class outside the window readers opens a `memory.events` counter: the typed readers of `EventCounts` are called by `OwnSnapshot` and `WindowReader` alone (a live read in the seal adapter is red).
    @ArchTest
    static void onlyTheWindowReadersReadMemoryEventsCounters(JavaClasses classes) {
        noClasses().that()
                 .haveNameNotMatching(READERS)
                 .should()
                 .callMethod(EVENT_COUNTS, "eventCounts", "org.pragmatica.temper.v2.agent.seam.HostTable")
                 .orShould()
                 .callMethod(EVENT_COUNTS,
                             "eventCounts",
                             "org.pragmatica.temper.v2.agent.seam.HostFiles",
                             HOST_PATH,
                             "java.lang.String")
                 .because("I-W1/I-W2: the job's own counters are read by OwnSnapshot, the comparison counters by WindowReader; nothing else reads a cgroup's memory.events")
                 .check(classes);
    }

    /// The file's own name is spelled by its three users only: the unit's copy writer (`EventsCopy`), the snapshot and the window reader.
    @ArchTest
    static void onlyTheirOwnReadersNameTheMemoryEventsFile(JavaClasses classes) {
        noClasses().that()
                 .haveNameNotMatching(".*\\.(OwnSnapshot|WindowReader|EventsCopy|HostPath)(\\$.*)?")
                 .should()
                 .accessField(HOST_PATH, "CGROUP_MEMORY_EVENTS")
                 .because("I-W1: no other path to the job's memory.events, live or copy")
                 .check(classes);
    }

    /// The live read of a job's cgroup (`WindowReader.ownEvents`) has one caller: the snapshot.
    @ArchTest
    static void onlyTheOwnSnapshotReadsTheJobsOwnCgroup(JavaClasses classes) {
        noClasses().that()
                 .doNotHaveFullyQualifiedName(WINDOW_PKG + "OwnSnapshot")
                 .and()
                 .doNotHaveFullyQualifiedName(WINDOW_PKG + "WindowReader")
                 .should()
                 .callMethod(WINDOW_PKG + "WindowReader", "ownEvents", "java.util.List")
                 .because("I-W1: one snapshot of the job's own memory.events; the seal does not read it again, live or otherwise")
                 .check(classes);
    }

    /// A sample is built by the window reader alone (and by the grant's JSON codec, which reflects and reads a baseline the reader wrote). The comparison counters inside it are `ComparisonCgroups.Picked`, a type only the picker can make
    /// (private constructor, so a root or sibling that skips the picker does not compile); the sample's own constructor and factory take `Picked`, not a map, so a bypass with a hand-built map does not compile; this rule keeps the constructor and factory with the reader (I-W2, F-B).
    @ArchTest
    static void onlyTheWindowReaderBuildsAWindowSample(JavaClasses classes) {
        noClasses().that()
                 .haveNameNotMatching(WINDOW_PKG.replace(".", "\\.") + "(WindowReader|WindowSample)(\\$.*)?")
                 .should()
                 .callMethod(SAMPLE, "windowSample", SAMPLE_PARAMS)
                 .orShould()
                 .callConstructor(SAMPLE, SAMPLE_PARAMS)
                 .because("I-W2: a sample's comparison counters come from the reader through the picker; a hand-built sample is a comparison that skipped it")
                 .check(classes);
    }

    @ArchTest
    static void onlyTheComparisonPickerNamesTheHolderOfTheDockerUnit(JavaClasses classes) {
        noClasses().that()
                 .doNotHaveFullyQualifiedName(PICKER)
                 .should()
                 .callMethod("org.pragmatica.temper.v2.agent.seam.HostText", "holdingGroup", "java.lang.String")
                 .because("I-W2: one function picks the comparison cgroups; a second picker is a second scope")
                 .check(classes);
    }

    /// F3: `V` counts the job units' kills too, so it is no evidence of a host kill. Its one reader is the `none` versus `other` row.
    @ArchTest
    static void hostOomNeverReadsTheGlobalKillCounter(JavaClasses classes) {
        var readers = classes.stream()
                             .flatMap(type -> type.getMethodCallsFromSelf().stream())
                             .filter(call -> call.getTarget().getOwner().getName().equals(WINDOW_DELTAS) && call.getTarget().getName().equals("vmstatOomKill"))
                             .map(call -> call.getOrigin().getFullName())
                             .toList();

        assertThat(readers).as("I-W2: host-oom is derived from job-free comparison cgroups and the journal; V stays for none versus other, read by this one method").containsExactly(NOTHING_KILLED);
    }

    /// Instrument check: the classes the rules above name exist and do what the rules assume, so no rule is green for want of a class.
    @ArchTest
    static void theNamedPlacesExistAndDoWhatTheRulesAssume(JavaClasses classes) {
        assertThat(classes.contain(PICKER)).as("the one picker of the comparison cgroups").isTrue();
        assertThat(callTargets(classes, PICKER)).contains("holdingGroup");
        assertThat(callTargets(classes, WINDOW_PKG + "WindowReader")).contains("windowSample");
        assertThat(callTargets(classes, WINDOW_PKG + "OwnSnapshot")).contains("ownEvents");
            }

    private static Stream<String> callTargets(JavaClasses classes, String owner) {
        return classes.get(owner)
                      .getMethodCallsFromSelf()
                      .stream()
                      .map(call -> call.getTarget()
                                       .getName());
    }
}

package org.pragmatica.temper.v2.cli.prove;

import java.util.TreeMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.Plan.Job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.FILE;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.classes;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.file;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.input;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.lists;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.noFile;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.plan;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.refusal;

/// The job rules of `temper prove` (temper#553 slice 3a).
class PlanTest {
    private static List<String> words(String line) {
        return List.of(line.split(" "));
    }

    private static List<List<String>> modulesOf(Plan plan) {
        return plan.jobs().stream().map(Job::modules).toList();
    }

    static Stream<Arguments> badSplits() {
        return Stream.of(Arguments.of("drops a class", List.of(List.of("ATest"), List.of("CTest")), "missing [BTest]"),
                         Arguments.of("lists twice", List.of(List.of("ATest", "BTest"), List.of("BTest", "CTest")), "listed twice [BTest]"),
                         Arguments.of("unknown class", List.of(List.of("ATest", "BTest"), List.of("CTest", "ZTest")), "unknown [ZTest]"),
                         Arguments.of("empty shard", List.of(List.of("ATest", "BTest", "CTest"), List.<String>of()), "empty shard 2"),
                         Arguments.of("too few lists", List.of(List.of("ATest", "BTest", "CTest")), "1 shard lists, 2 shards"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badSplits")
    void refuses_aSplit_thatIsNotTheModulesTestClasses(String name, List<List<String>> split, String expected) {
        var given = input(file(FILE), classes(), Map.of("split", split), Map.of(), "split/src/A.java");

        assertThat(refusal(given)).contains("split").contains(expected);
    }

    @Test
    void refuses_aShardedModule_withoutShardLists() {
        var given = input(file(FILE), classes(), Map.of(), Map.of(), "split/src/A.java");

        assertThat(refusal(given)).contains("split").contains("no shard lists");
    }

    @Test
    void namesUpToFive_ofTheClassesASplitDrops() {
        var own = classes();
        own.put("split", List.of("A1", "A2", "A3", "A4", "A5", "A6", "A7", "A8"));
        var given = input(file(FILE), own, Map.of("split", List.of(List.of("A1"), List.of("A2"))), Map.of(), "split/src/A.java");

        assertThat(refusal(given)).contains("missing [A3, A4, A5, A6, A7]").doesNotContain("A8");
    }

    @Test
    void testsAChangedModule_markedLeaveToCi_inAllItsShards() {
        var planned = plan(input(file(FILE), "split/src/A.java"));

        assertThat(planned.leftToCi()).isEmpty();
        assertThat(planned.jobs()).containsExactly(
            Job.job(List.of("split"), Option.some(1), 5, 66, words("--bootstrap split,tool --tests ATest,BTest -- -pl split test")),
            Job.job(List.of("split"), Option.some(2), 5, 66, words("--bootstrap split,tool --tests CTest -- -pl split test")));
    }

    @Test
    void leavesADependentOnlyModule_toCi_withItsReason() {
        var planned = plan(input(file(FILE), "lib/src/L.java"));

        assertThat(planned.leftToCi()).containsOnlyKeys("split");
        assertThat(planned.leftToCi().get("split")).contains("only depends on a change");
        assertThat(planned.jobs()).containsExactly(
            Job.job(List.of("app", "lib"), Option.none(), 8, 30, words("--bootstrap app,lib,tool -- -pl app,lib -fae verify -Dx=1")));
    }

    @Test
    void leavesNothingOut_withoutAFile() {
        var planned = plan(input(noFile(), "lib/src/L.java"));

        assertThat(planned.leftToCi()).isEmpty();
        assertThat(planned.jobs()).containsExactly(
            Job.job(List.of("app", "lib", "split"), Option.none(), 4, 30,
                    words("--bootstrap app,lib,split -- -pl app,lib,split -fae verify")));
    }

    @Test
    void buildsASelectedModule_withoutTests_inTheGroup_butNotInTheInstallStep() {
        var planned = plan(input(noFile(), without("app"), lists(), Map.of(), "lib/src/L.java"));

        assertThat(planned.noTestClasses()).containsExactly("app");
        assertThat(planned.nothingSelected()).isEqualTo(Option.none());
        assertThat(planned.jobs()).containsExactly(
            Job.job(List.of("app", "lib", "split"), Option.none(), 4, 30,
                    words("--bootstrap lib,split -- -pl app,lib,split -fae verify")));
    }

    @Test
    void installsWhatAModuleWithoutTests_dependsOn() {
        var planned = plan(input(noFile(), without("app", "top", "e2e"), lists(), Map.of(), "app/src/A.java"));

        assertThat(planned.jobs()).containsExactly(
            Job.job(List.of("app", "top"), Option.none(), 4, 30, words("--bootstrap lib -- -pl app,top -fae verify")),
            // the profile's module cannot be named in the install step, so what it depends on is, tests or not
            Job.job(List.of("e2e"), Option.none(), 4, 30, words("--bootstrap app,lib -- -f e2e/pom.xml -Pextra verify")));
    }

    @Test
    void saysNothingSelected_whenNoSelectedModuleHasATest_thoughItIsBuilt() {
        var planned = plan(input(noFile(), without("app", "top", "e2e"), lists(), Map.of(), "app/src/A.java"));

        assertThat(planned.jobs()).isNotEmpty();
        assertThat(planned.nothingSelected()).isEqualTo(Option.some("no test is selected"));
    }

    @Test
    void buildsAModuleWithoutTestsAndWithoutUpstream_inAJobTheBuildAccepts() {
        var classes = classes();
        classes.remove("lib");

        var planned = plan(input(file(FILE), classes, lists(), Map.of(), "lib/src/A.java"));

        assertThat(planned.noTestClasses()).containsExactly("lib");
    }

    @Test
    void leavesADependentOnlyModule_withoutTests_toCi() {
        var planned = plan(input(file(FILE), without("split"), lists(), Map.of(), "lib/src/L.java"));

        assertThat(planned.leftToCi()).containsOnlyKeys("split");
        assertThat(planned.noTestClasses()).isEmpty();
        assertThat(modulesOf(planned)).containsExactly(List.of("app", "lib"));
    }

    private static Map<String, List<String>> without(String... modules) {
        var own = classes();
        List.of(modules).forEach(own::remove);
        return own;
    }

    @Test
    void reportsAnOtherFile_noRuleCovers() {
        var planned = plan(input(noFile(), "bin/run.sh"));

        assertThat(planned.uncovered()).containsExactly("bin/run.sh");
        assertThat(planned.jobs()).isEmpty();
        assertThat(planned.nothingSelected()).isEqualTo(Option.some("no test is selected"));
    }

    @Test
    void saysNothingSelected_onlyWhenNoJobIs() {
        assertThat(plan(input(noFile(), "lib/src/L.java")).nothingSelected()).isEqualTo(Option.none());
    }

    @Test
    void takesTheFirstRule_thatMatchesAnOtherFile() {
        assertThat(modulesOf(plan(input(file(FILE), "site/a/page.css")))).containsExactly(List.of("app"));
        assertThat(modulesOf(plan(input(file(FILE), "bin/run.sh")))).containsExactly(List.of("checks"));
    }

    @Test
    void addsTheReader_ofAFileAModuleOwns_orNot() {
        assertThat(modulesOf(plan(input(file(FILE), "lib/README.md")))).containsExactly(List.of("app", "checks", "lib"));
        assertThat(modulesOf(plan(input(file(FILE), "site/data/x.json")))).containsExactly(List.of("app"), List.of("e2e"));
    }

    @Test
    void doesNotRedirectAPom_underAGlob() {
        var planned = plan(input(file("""
            {"otherFiles": {"*.xml": "checks"}, "readBy": {"*.xml": "top"}}"""), "bin/fixture/pom.xml"));

        assertThat(planned.jobs()).isEmpty();
        assertThat(planned.uncovered()).containsExactly("bin/fixture/pom.xml");
    }

    @Test
    void skipsARule_forAModuleNotInTheReactor_andListsIt() {
        var planned = plan(input(file("""
            {"buildFirst": ["gone"], "memoryGiB": {"using:away": 9}, "modules": {"ghost": {"ownJob": true}},
             "otherFiles": {"bin/**": "nowhere", "*": "checks"}}"""), "bin/run.sh"));

        assertThat(planned.unusedEntries()).containsExactly("buildFirst: gone",
                                                            "memoryGiB.using:away",
                                                            "modules.ghost",
                                                            "otherFiles.bin/**: nowhere");
        assertThat(modulesOf(planned)).containsExactly(List.of("checks"));
    }

    @Test
    void givesAProfileModule_itsOwnJob_withTheProfile() {
        var planned = plan(input(noFile(), "e2e/src/E.java", "lib/src/L.java"));

        assertThat(modulesOf(planned)).containsExactly(List.of("app", "lib", "split"), List.of("e2e"));
        assertThat(planned.jobs().get(1).arguments()).isEqualTo(words("--bootstrap app,lib -- -f e2e/pom.xml -Pextra verify"));
    }

    @Test
    void runsAnOwnJobModule_whole_withItsArguments_andInstallsEverythingFirst() {
        var planned = plan(input(file(FILE), "e2e/src/E.java"));

        assertThat(planned.jobs()).containsExactly(
            Job.job(List.of("e2e"), Option.none(), 8, 30,
                    words("--bootstrap app,checks,lib,split,tool,top -- -f e2e/pom.xml -Pextra verify -De=1 "
                          + "-Dsurefire.excludedGroups=Slow,Heavy -Dfailsafe.excludedGroups=quarantine,Heavy")));
    }

    @Test
    void compilesAModuleLeftToCi_andRunsNoTestOfIt() {
        var planned = plan(input(file("""
            {"modules": {"e2e": {"leaveToCI": "needs a database"}}}"""), "e2e/src/E.java"));

        assertThat(planned.leftToCi()).containsExactly(Map.entry("e2e", "needs a database"));
        assertThat(planned.jobs()).extracting(Job::arguments)
                                  .containsExactly(words("--bootstrap app,lib -- -f e2e/pom.xml -Pextra test-compile"));
    }

    @Test
    void givesMemory_byTheModuleTheJobUses() {
        assertThat(plan(input(file(FILE), "app/src/A.java")).jobs().getFirst().memoryGiB()).isEqualTo(8);
        assertThat(plan(input(file(FILE), "bin/run.sh")).jobs().getFirst().memoryGiB()).isEqualTo(4);
        assertThat(plan(input(file(FILE), "bin/run.sh", "tool/src/T.java", "site/x")).jobs().getFirst().memoryGiB()).isEqualTo(8);
        assertThat(plan(input(file("""
            {"memoryGiB": {"default": 3, "severalModules": 7}}"""), "checks/src/C.java", "tool/src/T.java", "top/src/T.java"))
                       .jobs().getFirst().memoryGiB()).isEqualTo(7);
    }

    @Test
    void puts_longModules_intoJobsOfTheirOwn() {
        var seconds = Map.of("lib", 1000.0, "app", 700.0, "split", 500.0);
        var planned = plan(input(noFile(), classes(), lists(), seconds, "lib/src/L.java"));

        assertThat(modulesOf(planned)).containsExactly(List.of("lib"), List.of("app"), List.of("split"));
        assertThat(planned.jobs().getFirst().limitMinutes()).isEqualTo(49);
    }

    @Test
    void putsAShortRest_withTheLastLongModule() {
        var seconds = Map.of("lib", 1000.0, "app", 700.0, "split", 100.0);

        assertThat(modulesOf(plan(input(noFile(), classes(), lists(), seconds, "lib/src/L.java"))))
            .containsExactly(List.of("lib"), List.of("app", "split"));
    }

    @Test
    void limitsTheTime_between30And240Minutes() {
        var planned = plan(input(noFile(), classes(), lists(), Map.of("lib", 90000.0), "lib/src/L.java"));

        assertThat(planned.jobs().getFirst().limitMinutes()).isEqualTo(240);
    }

    private static final String DOCUMENTS = """
        {"documents": {"**/.internal/**/*.md": [], "*.txt.md": [], "*.md": ["checks"]}, "readBy": {"*.md": "e2e"}, "otherFiles": {"*": "app"}}""";

    @Test
    void aDocumentInAModule_selectsItsReader_notTheModuleOrItsDependents() {
        var planned = plan(input(file(DOCUMENTS), "lib/README.md"));

        assertThat(modulesOf(planned)).containsExactly(List.of("checks"));
        assertThat(planned.uncovered()).isEmpty();
    }

    @Test
    void aDocumentNoModuleReads_selectsNothing() {
        var planned = plan(input(file(DOCUMENTS), "lib/.internal/notes.md", ".internal/x.md"));

        assertThat(planned.jobs()).isEmpty();
        assertThat(planned.uncovered()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lib/src/main/resources/x.md", "lib/src/test/resources/x.md"})
    void aDocumentUnderSrc_selectsItsModule(String path) {
        var planned = plan(input(file("{\"documents\": {\"*.md\": []}}"), path));

        assertThat(planned.jobs()).flatExtracting(Job::modules).contains("lib", "app");
    }

    @ParameterizedTest
    @ValueSource(strings = {".temper/notes.md", "lib/.temper/notes.md", ".mvn/notes.md", "lib/.mvn/notes.md",
                            "lib/src/main/resources/notes.md"})
    void aPathUnderSrcTemperOrMvn_isNeverADocument(String path) {
        var planned = input(file("{\"documents\": {\"*.md\": []}}"), path);

        assertThat(planned.scope().fates().get(path)).isNotInstanceOf(Fate.Document.class);
    }

    @Test
    void aFileNoPatternMatches_selectsItsModule() {
        var planned = input(file("{\"documents\": {\"docs/*.md\": []}}"), "lib/README.md");

        assertThat(planned.scope().changed()).containsExactly("lib");
    }

    @Test
    void theFirstPatternThatMatches_namesTheOnlyReaders() {
        var documents = file("{\"documents\": {\"lib/*.md\": [\"checks\"], \"*.md\": [\"e2e\"]}}");

        assertThat(modulesOf(plan(input(documents, "lib/a.md")))).containsExactly(List.of("checks"));
        assertThat(modulesOf(plan(input(documents, "app/a.md")))).containsExactly(List.of("e2e"));
    }

    @Test
    void aDocumentWithTwoReaders_selectsBoth() {
        var planned = plan(input(file("{\"documents\": {\"*.md\": [\"checks\", \"top\"]}}"), "lib/a.md"));

        assertThat(planned.jobs()).flatExtracting(Job::modules).contains("checks", "top").doesNotContain("lib", "app");
    }

    @Test
    void aNestedChangelog_isReadApartFromTheRootOne() {
        var documents = file("{\"documents\": {\"*/**/CHANGELOG.md\": [\"checks\"], \"CHANGELOG.md\": []}}");

        assertThat(modulesOf(plan(input(documents, "lib/CHANGELOG.md")))).containsExactly(List.of("checks"));
        assertThat(plan(input(documents, "CHANGELOG.md")).jobs()).isEmpty();
    }

    @Test
    void aReaderNotInTheReactor_isListed_andTheOthersRead() {
        var planned = plan(input(file("{\"documents\": {\"*.md\": [\"nope\", \"checks\"]}}"), "lib/README.md"));

        assertThat(modulesOf(planned)).containsExactly(List.of("checks"));
        assertThat(planned.unusedEntries()).containsExactly("documents.*.md: nope");
        assertThat(planned.uncovered()).isEmpty();
    }

    @Test
    void aDocumentWhoseReadersAreAllMissing_isUncovered_andNoLaterPatternIsAsked() {
        var planned = plan(input(file("{\"documents\": {\"lib/*.md\": [\"nope\"], \"*.md\": [\"checks\"]}}"), "lib/README.md"));

        assertThat(planned.jobs()).isEmpty();
        assertThat(planned.uncovered()).containsExactly("lib/README.md");
        assertThat(planned.unusedEntries()).containsExactly("documents.lib/*.md: nope");
    }

    @Test
    void aReaderListOfReadBy_addsEachModule() {
        var planned = plan(input(file("{\"readBy\": {\"*.md\": [\"checks\", \"top\"]}}"), "lib/src/x.md"));

        assertThat(planned.jobs()).flatExtracting(Job::modules).contains("lib", "checks", "top");
    }

    // ---- scanners left to CI

    private static final String SCANNERS = """
        {"readersLeftToCI": {"*.java": ["checks", "nope"], "lib/pom.xml": "top"}}""";

    @Test
    void aScannerThePlanDoesNotTest_isLeftToCi_andAddsNoJob() {
        var planned = plan(input(file(SCANNERS), "split/src/S.java"));

        assertThat(planned.scannersLeftToCi()).containsExactly("checks");
        assertThat(planned.jobs()).isEqualTo(plan(input(file("{}"), "split/src/S.java")).jobs());
        assertThat(planned.unusedEntries()).containsExactly("readersLeftToCI.*.java: nope");
    }

    @Test
    void aScannerThatIsAlsoLeftToCiAsADependent_isNamedOnce() {
        var settings = """
            {"modules": {"top": {"ownJob": true, "ifOnlyDependent": "leave to CI"}}, "readersLeftToCI": {"*.java": "top"}}""";
        var planned = plan(input(file(settings), "app/src/A.java"));

        assertThat(planned.leftToCi()).containsKey("top");
        assertThat(planned.scannersLeftToCi()).isEmpty();
    }

    // ---- timings

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "1e999", "-1"})
    void refuses_aTiming_thatIsNotAFiniteNumberOfZeroOrMore(String seconds) {
        var rules = new TreeMap<>(Map.of("t.txt", "(?<name>\\w+)=(?<seconds>\\S+)"));

        var refused = Timings.read(rules, Map.of("t.txt", "A=1\nB=" + seconds))
                             .fold(cause -> cause.message(), timings -> "not refused: " + timings);

        assertThat(refused).contains("t.txt").contains("B=" + seconds);
    }

    @Test
    void aScannerThatIsTested_isNotNamed() {
        assertThat(plan(input(file("{\"readersLeftToCI\": {\"*.java\": \"lib\"}}"), "lib/src/L.java")).scannersLeftToCi()).isEmpty();
    }

    @Test
    void aPom_isLookedUpForScanners() {
        assertThat(plan(input(file(SCANNERS), "lib/pom.xml")).scannersLeftToCi()).containsExactly("top");
    }

    @Test
    void aDocument_isNotLookedUpForScanners() {
        var both = file("{\"documents\": {\"*.md\": []}, \"readersLeftToCI\": {\"*\": \"checks\"}}");

        assertThat(plan(input(both, "lib/README.md")).scannersLeftToCi()).isEmpty();
        assertThat(plan(input(both, "lib/notes.txt")).scannersLeftToCi()).containsExactly("checks");
    }

    private static PlanInput splitTimed(List<List<String>> split) {
        var own = classes();
        own.put("split", List.of("T1Test", "T2Test", "T3Test", "T4Test", "T5Test", "T6Test"));
        var seconds = Map.of("T1Test", 1000.0, "T2Test", 2000.0, "T3Test", 3000.0, "T4Test", 4000.0);

        return input(file(FILE), own, Map.of("split", split), seconds, "split/src/S.java");
    }

    @Test
    void aClassWithoutATiming_weighsThe75thPercentileOfTheModulesTimedClasses() {
        var planned = plan(splitTimed(List.of(List.of("T5Test"), List.of("T1Test", "T2Test", "T3Test", "T4Test", "T6Test"))));

        // p75 of 1000..4000 is 3250 s; 2 * (8 + 3250 / 60) = 124
        assertThat(planned.jobs().getFirst().limitMinutes()).isEqualTo(124);
    }

    @Test
    void aShardWithNoTimedClass_weighsEveryOneByThePercentile() {
        var planned = plan(splitTimed(List.of(List.of("T5Test", "T6Test"), List.of("T1Test", "T2Test", "T3Test", "T4Test"))));

        // 2 * 3250 s: 2 * (8 + 6500 / 60) = 232
        assertThat(planned.jobs().getFirst().limitMinutes()).isEqualTo(232);
    }

    @Test
    void theSecondsOfAModule_beatTheTimingFiles() {
        var planned = plan(input(file("{\"modules\": {\"lib\": {\"seconds\": 3000}}}"), classes(), lists(),
                                 Map.of("lib", 600.0), "lib/src/L.java"));

        // lib's 3000 s and two modules of its group at 20 s: 2 * (8 + 3040 / 60) = 117; lib's timing of 600 s would give 37
        assertThat(planned.jobs().getFirst().limitMinutes()).isEqualTo(117);
    }

    @Test
    void theSecondsOfAShardedModule_areDividedAmongShards_whenNoClassIsTimed() {
        var planned = plan(input(file("{\"modules\": {\"split\": {\"shards\": 2, \"splitter\": \"s\", \"goal\": \"test\", \"seconds\": 6000}}}"),
                                 "split/src/S.java"));

        assertThat(planned.jobs()).extracting(Job::limitMinutes).containsExactly(116, 116);
    }

    @Test
    void givesEqualJobs_forShuffledInputs() {
        var changed = new ArrayList<>(List.of("lib/src/L.java", "e2e/src/E.java", "bin/run.sh", "split/src/S.java", "lib/README.md"));
        var expected = plan(input(file(FILE), changed.toArray(String[]::new)));
        var random = new Random(7);

        for (var round = 0; round < 10; round++) {
            var own = new LinkedHashMap<String, List<String>>();
            var keys = new ArrayList<>(classes().keySet());
            Collections.shuffle(keys, random);
            keys.forEach(key -> own.put(key, shuffled(classes().get(key), random)));
            var split = Map.of("split", lists().get("split").stream().map(list -> shuffled(list, random)).toList());

            Collections.shuffle(changed, random);

            assertThat(plan(input(file(FILE), own, split, Map.of(), changed.toArray(String[]::new)))).isEqualTo(expected);
        }
        assertThat(expected.jobs()).hasSize(4);
    }

    private static List<String> shuffled(List<String> list, Random random) {
        var copy = new ArrayList<>(list);
        Collections.shuffle(copy, random);
        return copy;
    }

    static Stream<Arguments> everyFixture() {
        var noAppTests = classes();
        noAppTests.remove("app");
        var onlyLeft = classes();
        onlyLeft.put("e2e", List.of("BlueIT"));
        return Stream.of(Arguments.of("lib with the file", input(file(FILE), "lib/src/L.java"), Set.of("app", "lib", "split")),
                         Arguments.of("lib without", input(noFile(), "lib/src/L.java"), Set.of("app", "lib", "split")),
                         Arguments.of("shards", input(file(FILE), "split/src/S.java"), Set.of("split")),
                         Arguments.of("no tests", input(file(FILE), noAppTests, lists(), Map.of(), "lib/src/L.java"), Set.of("app", "lib", "split")),
                         Arguments.of("all left", input(file(FILE), onlyLeft, lists(), Map.of(), "e2e/src/E.java"), Set.of("e2e")),
                         Arguments.of("profile", input(noFile(), "e2e/src/E.java", "lib/src/L.java"), Set.of("app", "lib", "split", "e2e")),
                         Arguments.of("globs", input(file(FILE), "site/data/x", "bin/run.sh"), Set.of("app", "e2e", "checks")),
                         Arguments.of("everything", input(file(FILE), ".mvn/maven.config"),
                                      Set.of("", "tool", "lib", "app", "top", "split", "checks", "e2e")),
                         Arguments.of("nothing", input(noFile(), "bin/run.sh"), Set.of()));
    }

    /// ENFORCER: nothing selected is lost. Every selected module ends in exactly one of: a job (with all its shards) or left to CI.
    @ParameterizedTest(name = "{0}")
    @MethodSource("everyFixture")
    void putsEverySelectedModule_inExactlyOnePlace(String name, PlanInput given, Set<String> selected) {
        var planned = plan(given);
        var places = new HashMap<String, List<String>>();

        planned.jobs()
               .forEach(job -> job.modules()
                                  .forEach(module -> places.computeIfAbsent(module, _ -> new ArrayList<>())
                                                           .add(job.shard().map(n -> "shard " + n).or("job"))));
        planned.leftToCi()
               .keySet()
               .forEach(module -> places.computeIfAbsent(module, _ -> new ArrayList<>()).add("left"));

        assertThat(places.keySet()).isEqualTo(selected);
        places.values()
              .forEach(found -> assertThat(found).isIn(List.of("job"),
                                                       List.of("left"),
                                                       List.of("shard 1", "shard 2")));
    }
}

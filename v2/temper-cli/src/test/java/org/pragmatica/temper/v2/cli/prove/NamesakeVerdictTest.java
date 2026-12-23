package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.Records.clean;
import static org.pragmatica.temper.v2.cli.prove.Records.record;

/// A counted class whose name stands in another module that ran tests, or may have, blocks a passed run (temper#553).
class NamesakeVerdictTest {
    private static final String METHOD = " {\n    @Test\n    void t() {}\n}\n";

    private static ModuleCount row(String module, int testcases) {
        return ModuleCount.moduleCount(module, "surefire", testcases, 0, 0);
    }

    private static Plan.Required required() {
        return Plan.Required.required(Plan.Job.job(List.of("lib"), Option.none(), 4, 30, List.of()),
                                      new TreeMap<>(Map.of("lib", List.of("p.XTest"))),
                                      new TreeSet<>(),
                                      new TreeMap<>(Map.of("p.XTest", new TreeSet<>(Set.of("app", "lib")))));
    }

    private static List<String> blockers(List<ModuleCount> rows) {
        return TestsRan.of(required(), record(clean().reported("p.XTest").rows(rows))).blockers();
    }

    /// The probe of the review: one module's report stands for the same class of another.
    @Test
    void blocks_oneReportForTwoModules() {
        var classes = Map.of("app", List.of("p.XTest"), "lib", List.of("p.XTest"));
        var file = ProveFixtures.noFile();
        var input = ProveFixtures.input(file, classes, Map.of(), Map.of(), "lib/src/main/java/A.java");
        var job = Plan.Job.job(List.of("app", "lib"), Option.none(), 4, 30, List.of());
        var required = Jobs.required(input, List.of(job), List.of(), List.of()).getFirst();
        var run = record(clean().reported("p.XTest").rows(List.of(row("app", 1), row("lib", 1))));

        assertThat(TestsRan.of(required, run).blockers())
            .containsExactly("p.XTest stands in app and lib: the report does not say which of them ran",
                             "p.XTest stands in lib and app: the report does not say which of them ran");
    }

    /// The plan for a change in lib, where lib and checks hold these test sources.
    private static Plan planned(Map<String, String> sources) {
        var report = TestReport.testReport(ProveFixtures.repository(), ProveFixtures.noFile(), sources, Map.of(),
                                           PomXml.pomXml())
                               .unwrap();

        return ProveFixtures.plan(ProveFixtures.input(ProveFixtures.noFile(), "lib/src/main/java/A.java").read(report));
    }

    private static Plan.Required ofLib(Plan plan) {
        return plan.required()
                   .stream()
                   .filter(job -> job.counted().containsKey("lib"))
                   .findFirst()
                   .orElseThrow();
    }

    @Test
    void names_aModuleThatIsNeitherSelectedNorCounting() {
        var plan = planned(Map.of("lib/src/test/java/p/XTest.java", "class XTest" + METHOD,
                                  "checks/src/test/java/p/XTest.java", "@Tag(\"Slow\")\nclass XTest" + METHOD));

        assertThat(plan.jobs()).noneMatch(job -> job.modules().contains("checks"));
        assertThat(ofLib(plan).namesakes()).containsExactly(Map.entry("p.XTest", new TreeSet<>(Set.of("checks", "lib"))));
    }

    /// Both full names come from the package line: two folders, one name.
    @Test
    void names_aClassInAnotherFolder_thatDeclaresTheSamePackage() {
        var plan = planned(Map.of("lib/src/test/java/old/XTest.java", "package p;\nclass XTest" + METHOD,
                                  "checks/src/test/java/p/XTest.java", "package p;\nclass XTest" + METHOD));

        assertThat(ofLib(plan).namesakes()).containsExactly(Map.entry("p.XTest", new TreeSet<>(Set.of("checks", "lib"))));
    }

    /// The same folder is no namesake where the packages differ.
    @Test
    void namesNone_whereOnlyTheFoldersAreTheSame() {
        var plan = planned(Map.of("lib/src/test/java/p/XTest.java", "package q;\nclass XTest" + METHOD,
                                  "checks/src/test/java/p/XTest.java", "package p;\nclass XTest" + METHOD));

        assertThat(ofLib(plan).namesakes()).isEmpty();
    }

    @Test
    void blocks_whenTheOtherModuleRanTests() {
        assertThat(blockers(List.of(row("lib", 1), row("app", 3))))
            .containsExactly("p.XTest stands in lib and app: the report does not say which of them ran");
    }

    @Test
    void blocks_whenTheOtherModulesNameBeginsWithThisOnes() {
        var required = Plan.Required.required(Plan.Job.job(List.of("lib"), Option.none(), 4, 30, List.of()),
                                              new TreeMap<>(Map.of("lib", List.of("p.XTest"))),
                                              new TreeSet<>(),
                                              new TreeMap<>(Map.of("p.XTest", new TreeSet<>(Set.of("lib", "lib-more")))));
        var run = record(clean().reported("p.XTest").rows(List.of(row("lib", 1), row("lib-more", 1))));

        assertThat(TestsRan.of(required, run).blockers())
            .containsExactly("p.XTest stands in lib and lib-more: the report does not say which of them ran");
    }

    @Test
    void passes_whenTheOtherModuleHasNoRowWithTests() {
        assertThat(blockers(List.of(row("lib", 1)))).isEmpty();
        assertThat(blockers(List.of(row("lib", 1), row("app", 0)))).isEmpty();
    }

    @Test
    void blocks_whenRowsWereDropped() {
        var rows = Stream.concat(Stream.of(row("lib", 1)),
                                 IntStream.range(0, 500).mapToObj(index -> row("m" + index, 1)))
                         .toList();

        assertThat(blockers(rows))
            .containsExactly("p.XTest stands in lib and app: the report does not say which of them ran");
    }
}

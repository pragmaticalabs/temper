package org.pragmatica.temper.v2.cli.prove;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.cli.prove.ProveFixtures.file;

/// Two modules that count one class by the same full name never stand in one job, on every path of grouping (temper#553).
class NamesakeJobsTest {
    private static List<List<String>> jobs(Map<String, List<String>> classes, Map<String, Double> seconds) {
        var files = new HashMap<String, String>();
        files.put("pom.xml",
                  ScopeTest.pom("root",
                                ProveFixtures.TESTS
                                + ScopeTest.modules(classes.keySet().stream().sorted().toArray(String[]::new))));
        classes.keySet()
               .forEach(module -> files.put(module + "/pom.xml",
                                            ScopeTest.child(module.substring(module.lastIndexOf('/') + 1), "root", "")));

        var none = ProveFixtures.noFile();
        var scope = Scope.scope(ScopeInput.scopeInput(files, files, classes.keySet().stream().map(module -> module + "/src/main/java/A.java").toList()), none.documents(), PomXml.pomXml())
                         .unwrap();

        return modulesOf(ProveFixtures.plan(PlanInput.planInput(scope, files, none, classes, Map.of(), seconds)));
    }

    private static List<List<String>> modulesOf(Plan plan) {
        return plan.jobs()
                   .stream()
                   .map(Plan.Job::modules)
                   .toList();
    }

    private static final List<String> X = List.of("p.XTest");

    private static List<String> own(String name) {
        return List.of("p." + name + "Test");
    }

    static Stream<Arguments> paths() {
        return Stream.of(Arguments.of("all in one job",
                                      Map.of("a", X, "b", X, "c", own("C")),
                                      Map.of(),
                                      List.of(List.of("a", "c"), List.of("b"))),
                         Arguments.of("small rest joined to the long module",
                                      Map.of("big", X, "b", X, "c", own("C")),
                                      Map.of("big", 1000.0),
                                      List.of(List.of("big", "c"), List.of("b"))),
                         Arguments.of("spread: the module goes to the least loaded job without its namesake",
                                      Map.of("a", X, "b", own("B"), "c", own("C"), "d", own("D"),
                                             "e", X, "f", own("F"), "g", own("G"), "h", own("H")),
                                      Map.of("a", 300.0, "b", 300.0, "c", 300.0, "d", 300.0,
                                             "e", 300.0, "f", 300.0, "g", 300.0, "h", 300.0),
                                      List.of(List.of("a"), List.of("b", "e", "f"), List.of("c", "g"), List.of("d", "h"))),
                         Arguments.of("above the usual number of jobs",
                                      Map.of("a", X, "b", X, "c", X, "d", X, "e", X),
                                      Map.of("a", 500.0, "b", 500.0, "c", 500.0, "d", 500.0, "e", 500.0),
                                      List.of(List.of("a"), List.of("b"), List.of("c"), List.of("d"), List.of("e"))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("paths")
    void separates_namesakes(String path, Map<String, List<String>> classes, Map<String, Double> seconds,
                             List<List<String>> expected) {
        assertThat(jobs(classes, seconds)).containsExactlyElementsOf(expected);
    }

    @Test
    void separates_aModuleThatHoldsTheNameWithoutCountingIt() {
        var files = ProveFixtures.repository();
        var input = ProveFixtures.input(ProveFixtures.noFile(), "lib/src/main/java/A.java");
        var sources = Map.of("lib/src/test/java/p/XTest.java", "class XTest {\n    @Test\n    void t() {}\n}\n",
                             "app/src/test/java/p/XTest.java", "abstract class XTest {}\n",
                             "app/src/test/java/p/YTest.java", "class YTest {\n    @Test\n    void t() {}\n}\n");
        var report = TestReport.testReport(files, file("{}"), sources, Map.of(), PomXml.pomXml()).unwrap();

        var jobs = modulesOf(ProveFixtures.plan(input.read(report)));

        assertThat(jobs).anyMatch(job -> job.contains("app")).anyMatch(job -> job.contains("lib"))
            .noneMatch(job -> job.contains("lib") && job.contains("app"));
    }

    /// The names pragmatica holds twice at 8ed3856c30.
    @Test
    void separates_theNamesakesOfARealRepository() {
        var rollback = "org.pragmatica.aether.controller.RollbackManagerTest";
        var cluster = "org.pragmatica.aether.deployment.cluster.ClusterDeploymentManagerTest";
        var node = "org.pragmatica.aether.deployment.node.NodeDeploymentManagerTest";
        var endpoint = "org.pragmatica.aether.endpoint.EndpointRegistryTest";
        var analytics = "org.pragmatica.aether.example.urlshortener.analytics.AnalyticsTest";
        var shortener = "org.pragmatica.aether.example.urlshortener.shortener.UrlShortenerTest";
        var classes = Map.of("aether/aether-control", List.of(rollback),
                             "aether/aether-deployment", List.of(cluster, node),
                             "aether/aether-invoke", List.of(endpoint),
                             "aether/node", List.of(rollback, cluster, node, endpoint),
                             "examples/url-shortener", List.of(analytics, shortener),
                             "examples/url-shortener-v2", List.of(analytics, shortener));

        assertThat(jobs(classes, Map.of()))
            .containsExactly(List.of("aether/aether-control", "aether/aether-deployment", "aether/aether-invoke",
                                     "examples/url-shortener"),
                             List.of("aether/node", "examples/url-shortener-v2"));
    }
}

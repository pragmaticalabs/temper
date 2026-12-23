package org.pragmatica.temper.v2.cli.prove.adapter;

import java.time.Duration;
import java.util.stream.Stream;
import java.util.stream.Collectors;
import java.util.Set;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.prove.Plan;
import org.pragmatica.temper.v2.cli.prove.PlanInput;
import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.temper.v2.cli.prove.ProveFile;
import org.pragmatica.temper.v2.cli.prove.Proving;
import org.pragmatica.temper.v2.cli.prove.Scope;
import org.pragmatica.temper.v2.cli.prove.ScopeInput;
import org.pragmatica.temper.v2.cli.prove.TestClasses;
import org.pragmatica.temper.v2.cli.prove.TestReport;
import org.pragmatica.temper.v2.cli.prove.Timings;


/// Reads a commit for `temper prove` from git objects, never the working tree. What could shrink the proof (`prove.json`, the
/// splitter, the timing files) comes from the branch point; the poms and the test sources from the head.
public sealed interface ProveSources {
    String FILE = ".temper/prove.json";
    Pattern GITHUB = Pattern.compile("github\\.com(?::\\d+)?[:/](?<repository>[^/]+/[^/]+?)(?:\\.git)?/*$");

    static ProofSources proveSources(Duration splitterLimit) {
        return (directory, base, head) -> Result.all(GitScope.commit(directory, base),
                                                     GitScope.commit(directory, head))
                                                .flatMap((from, to) -> GitScope.branchPoint(directory,
                                                                                            base,
                                                                                            head,
                                                                                            from,
                                                                                            to).map(point -> Commits.commits(directory,
                                                                                                                             from,
                                                                                                                             to,
                                                                                                                             point)))
                                                .flatMap(commits -> proving(commits, splitterLimit));
    }

    record Commits(String directory, String base, String head, String point) {
        static Commits commits(String directory, String base, String head, String point) {
            return new Commits(directory, base, head, point);
        }
    }

    private static Result<Proving> proving(Commits commits, Duration limit) {
        return Result.all(GitScope.input(commits.directory(),
                                         commits.point(),
                                         commits.head()),
                          proveFile(commits))
                     .flatMap((input, file) -> Scope.scope(input,
                                                           file.documents(),
                                                           PomXml.pomXml())
                                                    .flatMap(scope -> planned(commits, limit, input, file, scope)))
                     .mapError(Refusal::together);
    }

    private static Result<ProveFile> proveFile(Commits commits) {
        return GitScope.texts(commits.directory(),
                              commits.point(),
                              FILE::equals)
                       .flatMap(found -> ProveJson.proveJson().read(Option.option(found.get(FILE))));
    }

    private static Result<Proving> planned(Commits commits,
                                           Duration limit,
                                           ScopeInput input,
                                           ProveFile file,
                                           Scope scope) {
        return Result.all(GitScope.texts(commits.directory(),
                                         commits.head(),
                                         TestClasses::testSource),
                          GitScope.texts(commits.directory(),
                                         commits.point(),
                                         TestClasses::testSource),
                          GitScope.texts(commits.directory(),
                                         commits.point(),
                                         file.timings()::containsKey)
                                  .flatMap(found -> Timings.read(file.timings(),
                                                                 found)))
                     .flatMap((sources, before, timings) -> TestReport.testReport(input.head(),
                                                                                  file,
                                                                                  sources,
                                                                                  before,
                                                                                  PomXml.pomXml())
                                                                      .flatMap(report -> proved(commits,
                                                                                                limit,
                                                                                                PlanInput.planInput(scope,
                                                                                                                    input.head(),
                                                                                                                    file,
                                                                                                                    Map.of(),
                                                                                                                    Map.of(),
                                                                                                                    timings.seconds())
                                                                                                         .read(report),
                                                                                                sources.keySet(),
                                                                                                timings.missing())));
    }

    /// `unsplit` is the plan's input without the splitter's lists, `sources` the paths of the head's test sources.
    private static Result<Proving> proved(Commits commits,
                                          Duration limit,
                                          PlanInput unsplit,
                                          Set<String> sources,
                                          List<String> missing) {
        return shardLists(commits, limit, unsplit, sources).flatMap(lists -> Plan.plan(unsplit.split(lists),
                                                                                       PomXml.pomXml()))
                         .flatMap(plan -> moved(commits,
                                                unsplit.file(),
                                                plan).map(moved -> Proving.proving(commits.head(),
                                                                                   commits.point(),
                                                                                   unsplit.scope(),
                                                                                   plan,
                                                                                   missing,
                                                                                   moved,
                                                                                   repository(commits))));
    }

    private static Result<Map<String, List<List<String>>>> shardLists(Commits commits,
                                                                      Duration limit,
                                                                      PlanInput input,
                                                                      Set<String> sources) {
        var splitter = Splitter.splitter(commits.directory(), commits.point(), commits.head(), limit);

        return Plan.sharded(input,
                            PomXml.pomXml())
                   .flatMap(modules -> distinctNames(input, modules, sources))
                   .flatMap(modules -> split(splitter,
                                             input.file(),
                                             modules));
    }

    /// A shard names its classes by simple name, so two test classes of one name in a sharded module would run together.
    private static Result<List<String>> distinctNames(PlanInput input, List<String> modules, Set<String> sources) {
        var found = modules.stream()
                           .flatMap(module -> repeated(input.testClasses().getOrDefault(module,
                                                                                        List.of())).map(name -> namesakes(module,
                                                                                                                          name,
                                                                                                                          sources)))
                           .toList();

        return found.isEmpty()
               ? Result.success(modules)
               : Refusal.usage(String.join("\n", found)).result();
    }

    private static Stream<String> repeated(List<String> names) {
        return names.stream()
                    .filter(name -> Collections.frequency(names, name) > 1)
                    .distinct();
    }

    private static String namesakes(String module, String name, Set<String> sources) {
        var root = module.isEmpty()
                   ? "src/test/java/"
                   : module + "/src/test/java/";
        var files = sources.stream()
                           .filter(path -> path.startsWith(root) && path.endsWith("/" + name + ".java"))
                           .sorted()
                           .collect(Collectors.joining(" "));

        return module + ": two test classes are named " + name + ", which a shard cannot tell apart: " + files;
    }

    private static Result<Map<String, List<List<String>>>> split(Splitter splitter,
                                                                 ProveFile file,
                                                                 List<String> modules) {
        SortedMap<String, List<List<String>>> found = new TreeMap<>();

        for (var module : modules) {
            var rule = file.modules().get(module);
            var lists = splitter.lists(module,
                                       rule.splitter().or(""),
                                       rule.shards().or(0))
                                .onSuccess(split -> found.put(module, split));

            if (lists.isFailure()) {
                return lists.map(_ -> Map.of());
            }
        }

        return Result.success(found);
    }

    /// The modules the jobs build that the base changed since the branch point, by the rules of `Scope`.
    private static Result<List<String>> moved(Commits commits, ProveFile file, Plan plan) {
        return GitScope.input(commits.directory(),
                              commits.point(),
                              commits.base())
                       .flatMap(input -> Scope.scope(input,
                                                     file.documents(),
                                                     PomXml.pomXml()))
                       .map(changed -> changed.changed()
                                              .stream()
                                              .filter(plan.builds()::contains)
                                              .toList());
    }

    private static Option<String> repository(Commits commits) {
        return GitScope.originUrl(commits.directory()).flatMap(url -> Option.from(GITHUB.matcher(url)
                                                                                        .results()
                                                                                        .map(match -> match.group(1))
                                                                                        .findFirst()));
    }

    record unused() implements ProveSources {}
}

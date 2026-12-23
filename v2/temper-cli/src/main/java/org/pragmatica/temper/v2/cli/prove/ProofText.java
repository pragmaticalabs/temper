package org.pragmatica.temper.v2.cli.prove;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The plan as a person reads it. Every list of the plan is printed: nothing that is left out is left unsaid. The root module is `.`.
public sealed interface ProofText {
    int SHA = 10;

    static String proofText(Proving proving, String directory, String base) {
        return Stream.of(header(proving),
                         jobs(proving, directory, base),
                         leftOut(proving.plan()),
                         documents(proving),
                         doubts(proving),
                         warnings(proving))
                     .flatMap(lines -> lines)
                     .map(line -> line + "\n")
                     .collect(Collectors.joining());
    }

    /// Why no test runs.
    static Option<String> noTest(Proving proving) {
        return proving.plan()
                      .nothingSelected()
                      .map(_ -> reason(proving));
    }

    private static String reason(Proving proving) {
        var plan = proving.plan();

        if (proving.commit().equals(proving.branchPoint())) {
            return "the commit is already in the base";
        }

        if (!plan.noTestClasses().isEmpty()) {
            return "no selected module that is built has a test to run";
        }

        return plan.leftToCi()
                   .isEmpty()
               ? "the change selects no module"
               : "every selected module is left to CI";
    }

    private static Stream<String> header(Proving proving) {
        var scope = proving.scope();

        return Stream.of(Stream.of("commit " + shortened(proving.commit())
                                  + ", branch point " + shortened(proving.branchPoint())),
                         Stream.of("changed (" + scope.changed().size() + "): " + modules(scope.changed()),
                                   "dependents (" + scope.dependents().size() + "): " + modules(scope.dependents())),
                         scope.everything().stream().map(why -> "everything is selected: " + why))
                     .flatMap(lines -> lines);
    }

    private static Stream<String> jobs(Proving proving, String directory, String base) {
        var jobs = proving.plan().jobs();

        return IntStream.range(0,
                               jobs.size())
                        .boxed()
                        .flatMap(index -> job(proving,
                                              jobs.get(index),
                                              index + 1,
                                              directory,
                                              base));
    }

    private static Stream<String> job(Proving proving, Plan.Job job, int number, String directory, String base) {
        var what = job.shard()
                      .map(shard -> modules(job.modules()) + " shard " + shard)
                      .or("modules " + modules(job.modules()));
        var command = Stream.concat(Stream.of("temper",
                                              "build",
                                              "--src",
                                              directory,
                                              "--repo",
                                              proving.repository().or("<owner/repo>"),
                                              "--base",
                                              base,
                                              "--lane",
                                              "<lane>",
                                              "--mem",
                                              Integer.toString(job.memoryGiB()),
                                              "--deadline",
                                              Integer.toString(job.limitMinutes())),
                                    job.arguments().stream())
                            .map(ProofText::quoted)
                            .collect(Collectors.joining(" "));

        return Stream.of("job " + number
                        + ": " + what
                        + " (" + job.memoryGiB()
                        + " GiB, limit " + job.limitMinutes()
                        + " min)",
                         "  " + command);
    }

    /// Every changed path that was taken for a document, with what became of it.
    private static Stream<String> documents(Proving proving) {
        return proving.scope()
                      .fates()
                      .entrySet()
                      .stream()
                      .flatMap(entry -> entry.getValue() instanceof Fate.Document document
                                        ? Stream.of(documentLine(entry.getKey(),
                                                                 document))
                                        : Stream.empty());
    }

    private static String documentLine(String path, Fate.Document document) {
        var what = document.modules().isEmpty()
                   ? "document, changes no module: "
                   : "document a pom names, changes " + modules(document.modules()) + ": ";

        return what + path + " (" + readers(document) + ")";
    }

    private static String readers(Fate.Document document) {
        if (document.unread()) {
            return "no listed reader is in the reactor";
        }

        return "read by " + (document.readers()
                                     .isEmpty()
                             ? "none"
                             : modules(document.readers()));
    }

    private static Stream<String> leftOut(Plan plan) {
        var withoutTests = plan.noTestClasses()
                               .stream()
                               .filter(module -> !plan.classesLeftToCi()
                                                      .containsKey(module))
                               .toList();
        var allLeft = plan.noTestClasses().stream().filter(plan.classesLeftToCi()::containsKey).toList();
        var lines = new ArrayList<String>();

        listed("built, has no tests", withoutTests).onPresent(lines::add);
        listed("built, but every test class is left to CI", allLeft).onPresent(lines::add);
        plan.leftToCi().forEach((module, why) -> lines.add("left to CI: " + named(module) + " (" + why + ")"));
        plan.scannersLeftToCi()
            .forEach(module -> lines.add("left to CI: " + named(module) + " (scans sources outside itself; left to CI)"));
        plan.classesLeftToCi()
            .forEach((module, classes) -> classes.forEach((name, why) -> lines.add("class left to CI: " + named(module)
                                                                                  + " " + name
                                                                                  + " (" + why
                                                                                  + ")")));
        plan.noEffect()
            .forEach((module, unnamed) -> lines.add("leaveToCI of " + named(module)
                                                   + " has no effect, all its tests run: it does not name " + String.join(" ",
                                                                                                                          unnamed)));
        listed("changed paths that no module owns and no rule covers", plan.uncovered()).onPresent(lines::add);
        listed("prove.json entries that name nothing", plan.unusedEntries()).onPresent(lines::add);

        return lines.stream();
    }

    private static Stream<String> doubts(Proving proving) {
        var scope = proving.scope();

        return Stream.concat(scope.doubts()
                                  .entrySet()
                                  .stream()
                                  .flatMap(entry -> entry.getValue()
                                                         .stream()
                                                         .map(why -> "doubt, selected more: " + named(entry.getKey())
                                                                    + " (" + why
                                                                    + ")")),
                             listed("may read any file, so a change it reads can miss it",
                                    scope.readsAnything().stream().map(ProofText::named).toList()).stream());
    }

    private static Stream<String> warnings(Proving proving) {
        return Stream.concat(listed("timing files not at the branch point", proving.missingTimings()).stream(),
                             listed("WARN: merge the base first, sending will refuse this commit; the base changed",
                                    proving.baseMoved().stream().map(ProofText::named).toList()).stream());
    }

    private static Option<String> listed(String label, Collection<String> entries) {
        return entries.isEmpty()
               ? Option.none()
               : Option.some(label + ": " + String.join(" ",
                                                        entries.stream().map(ProofText::named).toList()));
    }

    private static String modules(List<String> modules) {
        return modules.isEmpty()
               ? "-"
               : modules.stream()
                        .map(ProofText::named)
                        .collect(Collectors.joining(" "));
    }

    private static String named(String module) {
        return module.isEmpty()
               ? "."
               : module;
    }

    private static String shortened(String sha) {
        return sha.substring(0,
                             Math.min(SHA, sha.length()));
    }

    /// One word of a POSIX shell.
    private static String quoted(String word) {
        return word.matches("[A-Za-z0-9_@%+=:,./-]+")
               ? word
               : "'" + word.replace("'", "'\"'\"'") + "'";
    }

    record unused() implements ProofText {}
}

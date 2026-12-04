package org.pragmatica.temper.v2.cli.github;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// The state of the required checks at one sha (port of v1 `RequiredChecks.judged`, D:1393): the newest run per name wins (a rerun
/// replaces the run it reran), a required name with no run is pending, a completed run that is not `success` is red (`neutral` and
/// `skipped` included), and red outranks pending. Nothing required is NOT green (G6).
public sealed interface RequiredChecks {
    record Green(int count) implements RequiredChecks {}

    /// Completed and not `success`: `name:conclusion` each. A stop, never a retry.
    record Red(List<String> failing) implements RequiredChecks {}

    record Pending(List<String> waiting) implements RequiredChecks {}

    /// No required check was read for the base: a NO (G6), since "every required check is green" would hold vacuously.
    record NoneRequired() implements RequiredChecks {}

    static RequiredChecks judged(List<String> required, List<CheckRun> runs) {
        return required.isEmpty()
               ? new NoneRequired()
               : judgedNonEmpty(required, latestPerName(runs));
    }

    private static RequiredChecks judgedNonEmpty(List<String> required, Map<String, CheckRun> latest) {
        var red = required.stream()
                          .filter(name -> isRed(latest, name))
                          .map(name -> name + ":" + latest.get(name)
                                                          .conclusion()
                                                          .or("none"))
                          .toList();
        var waiting = required.stream().filter(name -> !isGreen(latest, name)).toList();

        return ! red.isEmpty()
               ? new Red(red)
               : waiting.isEmpty()
                 ? new Green(required.size())
                 : new Pending(waiting);
    }

    private static Map<String, CheckRun> latestPerName(List<CheckRun> runs) {
        return runs.stream()
                   .collect(Collectors.toMap(CheckRun::name,
                                             Function.identity(),
                                             RequiredChecks::newer));
    }

    private static CheckRun newer(CheckRun one, CheckRun other) {
        return Comparator.comparing(RequiredChecks::startedOf).compare(one, other) >= 0
               ? one
               : other;
    }

    private static Instant startedOf(CheckRun run) {
        return run.startedAt()
                  .map(UtcInstant::value)
                  .or(Instant.MIN);
    }

    private static boolean isRed(Map<String, CheckRun> latest, String name) {
        return Option.option(latest.get(name))
                     .filter(RequiredChecks::completed)
                     .filter(run -> !succeeded(run))
                     .isPresent();
    }

    private static boolean isGreen(Map<String, CheckRun> latest, String name) {
        return Option.option(latest.get(name))
                     .filter(RequiredChecks::completed)
                     .filter(RequiredChecks::succeeded)
                     .isPresent();
    }

    private static boolean completed(CheckRun run) {
        return "completed".equals(run.status());
    }

    private static boolean succeeded(CheckRun run) {
        return run.conclusion()
                  .filter("success"::equals)
                  .isPresent();
    }
}

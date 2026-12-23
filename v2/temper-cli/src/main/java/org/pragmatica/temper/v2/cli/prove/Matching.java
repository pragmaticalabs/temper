package org.pragmatica.temper.v2.cli.prove;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.SubmitVerbs;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;


/// Which runs of the group are a job's: the same repository and commit, an ordinary build, and the same arguments, tests, its,
/// repeat count, network and bootstrap list. Memory, time limit and host are not compared.
///
/// MARKED GUESS: a run whose spec is not known could be any job's, so it is every job's: it can hold a job back and never
/// disappears among the runs that are not counted.
public record Matching(List<Job> jobs, List<GroupRun> notCounted) {
    /// A job and its runs, oldest first.
    public record Job(Plan.Required required, List<GroupRun> runs) {
        public static Job job(Plan.Required required, List<GroupRun> runs) {
            return new Job(required, List.copyOf(runs));
        }
    }

    public static Matching matching(List<Job> jobs, List<GroupRun> notCounted) {
        return new Matching(List.copyOf(jobs), List.copyOf(notCounted));
    }

    public static Result<Matching> matched(List<Plan.Required> jobs, List<GroupRun> runs, String repo, String sha) {
        var oldestFirst = runs.stream()
                              .sorted(Comparator.comparingLong(GroupRun::submittedAtMillis).thenComparing(GroupRun::ticket))
                              .toList();

        return Result.allOf(jobs.stream().map(required -> asked(required.job(), repo, sha)).toList()).map(asked -> assigned(jobs,
                                                                                                                            asked,
                                                                                                                            oldestFirst));
    }

    private static Result<RawSpec> asked(Plan.Job job, String repo, String sha) {
        return SubmitVerbs.buildSpec(submitted(job), repo, sha);
    }

    private static List<String> submitted(Plan.Job job) {
        return Stream.concat(Stream.of("--mem",
                                       String.valueOf(job.memoryGiB()),
                                       "--deadline",
                                       String.valueOf(job.limitMinutes())),
                             job.arguments().stream())
                     .toList();
    }

    private static Matching assigned(List<Plan.Required> jobs, List<RawSpec> asked, List<GroupRun> runs) {
        var matched = IntStream.range(0,
                                      jobs.size())
                               .mapToObj(index -> Job.job(jobs.get(index),
                                                          runs.stream()
                                                              .filter(run -> mayBe(run,
                                                                                   asked.get(index)))
                                                              .toList()))
                               .toList();
        var notCounted = runs.stream()
                             .filter(run -> matched.stream()
                                                   .noneMatch(job -> job.runs()
                                                                        .contains(run)))
                             .toList();

        return matching(matched, notCounted);
    }

    private static boolean mayBe(GroupRun run, RawSpec asked) {
        return run.spec()
                  .map(spec -> same(spec, asked))
                  .or(true);
    }

    private static boolean same(Spec run, RawSpec asked) {
        return builds(run, asked) && selects(run, asked);
    }

    private static boolean builds(Spec run, RawSpec asked) {
        return run.repo()
                  .equals(asked.repo())
               && run.sha()
                     .equals(asked.sha())
               && run.kind()
                     .text()
                     .equals(asked.kind())
               && run.args()
                     .equals(asked.args())
               && run.bootstrap()
                     .equals(asked.bootstrap());
    }

    private static boolean selects(Spec run, RawSpec asked) {
        return run.tests()
                  .equals(asked.tests())
               && run.its()
                     .equals(asked.its())
               && run.repeat() == asked.repeat()
               && run.net()
                     .text()
                     .equals(asked.net());
    }
}

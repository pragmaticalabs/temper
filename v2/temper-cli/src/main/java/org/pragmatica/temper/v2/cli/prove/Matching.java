package org.pragmatica.temper.v2.cli.prove;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.SubmitVerbs;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// Which runs of the group are a job's: the same repository and commit, an ordinary build, and the same arguments, tests, its,
/// repeat count, network and bootstrap list. Memory, time limit and host are not compared.
///
/// A run that no job matches is kept apart by type: an ordinary build of this repository and commit, or anything else.
///
/// A refused submit is listed without a spec and never ran: it is no job's, or one refusal would hold the commit back for good.
///
/// MARKED GUESS: any other run whose spec is not known could be any job's, so it is every job's: it can hold a job back or fail
/// it, never pass it, and never disappears among the runs that are not counted.
public record Matching(List<Job> jobs, List<Unmatched> unmatched) {
    /// A run that no job matches.
    public sealed interface Unmatched {
        GroupRun run();

        /// An ordinary build of this repository and commit, with other arguments, tests or settings than every job's.
        record OrdinaryBuild(GroupRun run) implements Unmatched {}

        /// A mutant, script or exec run, a run of another commit or repository, or one that does not say what was built.
        record Other(GroupRun run) implements Unmatched {}

        static Unmatched ordinaryBuild(GroupRun run) {
            return new OrdinaryBuild(run);
        }

        static Unmatched other(GroupRun run) {
            return new Other(run);
        }
    }

    /// A job and its runs, oldest first.
    public record Job(Plan.Required required, List<GroupRun> runs) {
        public static Job job(Plan.Required required, List<GroupRun> runs) {
            return new Job(required, List.copyOf(runs));
        }
    }

    public static Matching matching(List<Job> jobs, List<Unmatched> unmatched) {
        return new Matching(List.copyOf(jobs), List.copyOf(unmatched));
    }

    public static Result<Matching> matched(List<Plan.Required> jobs, List<GroupRun> runs, String repo, String sha) {
        var oldestFirst = runs.stream()
                              .filter(run -> !isReplaced(run, runs))
                              .sorted(Comparator.comparingLong(GroupRun::submittedAtMillis).thenComparing(GroupRun::ticket))
                              .toList();

        return Result.allOf(jobs.stream().map(required -> asked(required.job(), repo, sha)).toList()).map(asked -> assigned(jobs,
                                                                                                                            asked,
                                                                                                                            oldestFirst,
                                                                                                                            repo,
                                                                                                                            sha));
    }

    /// #576: a run the controller repeated by itself is no result (killed below the memory asked, a lost host): its replacement stands
    /// for it, as in the controller's own list, so a test that failed in it fails nothing.
    private static boolean isReplaced(GroupRun run, List<GroupRun> runs) {
        return runs.stream()
                   .flatMap(other -> other.original()
                                          .stream())
                   .anyMatch(run.ticket()::equals);
    }

    private static Result<RawSpec> asked(Plan.Job job, String repo, String sha) {
        return SubmitVerbs.buildSpec(submitted(job, job.memoryGiB()), repo, sha);
    }

    /// The flags and the command of a job's submit, at `memoryGiB`: what is matched is what is sent.
    public static List<String> submitted(Plan.Job job, int memoryGiB) {
        return Stream.concat(Stream.of("--mem",
                                       String.valueOf(memoryGiB),
                                       "--deadline",
                                       String.valueOf(job.limitMinutes())),
                             job.arguments().stream())
                     .toList();
    }

    private static Matching assigned(List<Plan.Required> jobs,
                                     List<RawSpec> asked,
                                     List<GroupRun> runs,
                                     String repo,
                                     String sha) {
        var matched = IntStream.range(0,
                                      jobs.size())
                               .mapToObj(index -> Job.job(jobs.get(index),
                                                          runs.stream()
                                                              .filter(run -> mayBe(run,
                                                                                   asked.get(index)))
                                                              .toList()))
                               .toList();
        var unmatched = runs.stream()
                            .filter(run -> matched.stream()
                                                  .noneMatch(job -> job.runs()
                                                                       .contains(run)))
                            .map(run -> unmatched(run, repo, sha))
                            .toList();

        return matching(matched, unmatched);
    }

    private static Unmatched unmatched(GroupRun run, String repo, String sha) {
        return run.spec()
                  .filter(spec -> ordinaryBuild(spec, repo, sha))
                  .isPresent()
               ? Unmatched.ordinaryBuild(run)
               : Unmatched.other(run);
    }

    private static boolean ordinaryBuild(Spec run, String repo, String sha) {
        return run.kind() == JobKind.BUILD
               && sameRepository(run.repo(), repo)
               && run.sha()
                     .equals(sha);
    }

    private static boolean mayBe(GroupRun run, RawSpec asked) {
        return run.spec()
                  .map(spec -> same(spec, asked))
                  .or(() -> !neverRan(run));
    }

    /// Asked of a run without a spec only: a submit the controller refused, for which none is listed.
    static boolean neverRan(GroupRun run) {
        return run.verdict()
                  .filter(Verdict.Refused.class::isInstance)
                  .isPresent();
    }

    private static boolean same(Spec run, RawSpec asked) {
        return builds(run, asked) && selects(run, asked);
    }

    private static boolean builds(Spec run, RawSpec asked) {
        return sameRepository(run.repo(), asked.repo())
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

    /// An owner/repo name is one repository however it is spelled: a failed run submitted as `Acme/Tool` counts for
    /// `acme/tool`.
    static boolean sameRepository(String left, String right) {
        return left.equalsIgnoreCase(right);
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

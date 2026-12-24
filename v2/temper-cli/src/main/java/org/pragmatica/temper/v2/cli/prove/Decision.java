package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.ModuleCount;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.spec.Spec;
import org.pragmatica.temper.v2.protocol.verdict.CauseTable;
import org.pragmatica.temper.v2.protocol.verdict.FailureKind;
import org.pragmatica.temper.v2.protocol.verdict.TicketCause;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;


/// The verdict on a commit and the state of each job: a function of the jobs, their runs and the repeats allowed alone, without
/// clock, network or printing.
///
/// The first of these that applies states a job: a test failed in one of its runs, or a run failed by the product (failed); a run
/// is not finished (open); no run (not sent); a run could not be read (undecided); a run passed and ran its tests (passed); the
/// last run's cause allows another (repeat); otherwise undecided.
///
/// A run that no job matches changes nothing, except an ordinary build of this repository and commit: a failed test in it
/// fails the commit; without one, a build that is not finished or cannot be read keeps the verdict from being passed.
///
/// One more run by hand (`--again`) is possible for an undecided job whose runs could all be read. It is counted from the runs: one that
/// neither the controller made as a replacement nor the command as its own repeat was made by hand.
///
/// MARKED GUESS: a module that ran no tests (`EMPTY`) is undecided, not failed.
public record Decision(Outcome outcome, List<Judged> jobs, List<NoJob> noJob) {
    public enum Effect {
        FAILED,
        HOLDS_OPEN,
        NONE
    }

    /// A run that no job matched, and what it did to the verdict.
    public record NoJob(GroupRun run, Effect effect) {
        public static NoJob noJob(GroupRun run, Effect effect) {
            return new NoJob(run, effect);
        }
    }

    /// `OPEN` is not an ending: a run is not finished, or a job has no run yet or may be repeated. Without a loop to go on, it
    /// is printed and exits as undecided.
    public enum Outcome {
        PASSED,
        FAILED,
        OPEN,
        UNDECIDED
    }

    private static final List<Integer> MEMORY_STEPS = List.of(4, 6, 8, 16);

    /// The state of one job.
    public sealed interface State {
        record NotSent() implements State {}

        record Open() implements State {}

        record Repeat(int memoryGiB) implements State {}

        record Passed() implements State {}

        record Failed(String reason) implements State {}

        record Undecided(String reason) implements State {}

        static State notSent() {
            return new NotSent();
        }

        static State open() {
            return new Open();
        }

        static State repeat(int memoryGiB) {
            return new Repeat(memoryGiB);
        }

        static State passed() {
            return new Passed();
        }

        static State failed(String reason) {
            return new Failed(reason);
        }

        static State undecided(String reason) {
            return new Undecided(reason);
        }
    }

    /// A job, its state, all its runs oldest first, and the counted classes that did not report but do not block.
    public record Judged(Plan.Required required, State state, List<GroupRun> runs, List<String> remarks) {
        public static Judged judged(Plan.Required required, State state, List<GroupRun> runs, List<String> remarks) {
            return new Judged(required, state, List.copyOf(runs), List.copyOf(remarks));
        }
    }

    public static Decision decision(Outcome outcome, List<Judged> jobs, List<NoJob> noJob) {
        return new Decision(outcome, List.copyOf(jobs), List.copyOf(noJob));
    }

    public static Decision decide(Matching matching, int repeatsAllowed) {
        return decide(matching, repeatsAllowed, Set.of());
    }

    /// `again` are the jobs, by index, that a person asked to send once more; it changes only those `again(matching)` names.
    public static Decision decide(Matching matching, int repeatsAllowed, Set<Integer> again) {
        var jobs = IntStream.range(0,
                                   matching.jobs().size())
                            .mapToObj(index -> asked(matching.jobs().get(index),
                                                     repeatsAllowed,
                                                     again.contains(index)))
                            .toList();
        var noJob = matching.unmatched().stream().map(Decision::noJob).toList();

        return decision(outcome(jobs, noJob), jobs, noJob);
    }

    /// The jobs, by index, that may be sent once more by hand.
    public static Set<Integer> again(Matching matching) {
        return IntStream.range(0,
                               matching.jobs().size())
                        .filter(index -> takesARunByHand(matching.jobs().get(index)))
                        .boxed()
                        .collect(Collectors.toUnmodifiableSet());
    }

    private static Judged asked(Matching.Job job, int repeatsAllowed, boolean again) {
        return again && takesARunByHand(job)
               ? without(job, State.repeat(memoryByHand(job)))
               : stated(job, repeatsAllowed);
    }

    /// The automatic repeat comes first: a job that still has it is not undecided.
    private static boolean takesARunByHand(Matching.Job job) {
        return stated(job, 1).state() instanceof State.Undecided
               && job.runs()
                     .stream()
                     .noneMatch(GroupRun::unreadable)
               && spent(job.runs()) - automatic(job) <= 1;
    }

    /// The runs nobody asked for: the controller's replacements, and the command's own repeat of a first run it may repeat.
    private static int automatic(Matching.Job job) {
        var replaced = job.runs().stream().flatMap(run -> run.original()
                                                             .stream()).distinct().toList();
        var first = job.runs().getFirst();
        var repeated = job.runs().size() > 1 && first.original().isEmpty() && !replaced.contains(first.ticket()) && repeatMemory(first,
                                                                                                                                 job.required()
                                                                                                                                    .job()).isPresent();

        return replaced.size() + (repeated
                                  ? 1
                                  : 0);
    }

    /// One step more after a run that needed more memory than it had, else what the last run had.
    private static int memoryByHand(Matching.Job job) {
        var last = job.runs().getLast();
        var memory = memory(last,
                            job.required().job());

        return cause(last).filter(cause -> cause == TicketCause.OOM_OWN || cause == TicketCause.OOM_JVM)
                    .flatMap(_ -> stepAbove(memory))
                    .or(memory);
    }

    private static NoJob noJob(Matching.Unmatched unmatched) {
        return NoJob.noJob(unmatched.run(), effect(unmatched));
    }

    private static Effect effect(Matching.Unmatched unmatched) {
        return switch (unmatched) {
            case Matching.Unmatched.OrdinaryBuild build -> effectOfBuild(build.run());
            case Matching.Unmatched.Other _ -> Effect.NONE;
        };
    }

    private static Effect effectOfBuild(GroupRun run) {
        if (hasFailedTest(run)) {
            return Effect.FAILED;
        }

        return isUnfinished(run) || run.unreadable()
               ? Effect.HOLDS_OPEN
               : Effect.NONE;
    }

    private static Outcome outcome(List<Judged> jobs, List<NoJob> noJob) {
        if (jobs.stream().anyMatch(job -> job.state() instanceof State.Failed) || any(noJob, Effect.FAILED)) {
            return Outcome.FAILED;
        }

        if (allPassed(jobs) && anyHasTests(jobs) && !any(noJob, Effect.HOLDS_OPEN)) {
            return Outcome.PASSED;
        }

        return jobs.stream()
                   .anyMatch(Decision::goesOn) || noJob.stream()
                                                       .anyMatch(Decision::goesOn)
               ? Outcome.OPEN
               : Outcome.UNDECIDED;
    }

    private static boolean goesOn(Judged job) {
        return job.state() instanceof State.NotSent || job.state() instanceof State.Open || job.state() instanceof State.Repeat;
    }

    /// MARKED GUESS: an ordinary build that cannot be read does not keep the loop waiting; nothing `prove` does changes it.
    private static boolean goesOn(NoJob run) {
        return run.effect() == Effect.HOLDS_OPEN && !run.run()
                                                        .unreadable();
    }

    /// The tickets of the jobs' runs that are not finished, the ones still followed after a failure.
    public List<String> running() {
        return jobs.stream()
                   .flatMap(job -> job.runs()
                                      .stream())
                   .filter(Decision::isUnfinished)
                   .map(GroupRun::ticket)
                   .distinct()
                   .toList();
    }

    /// The runs that keep the commit from being passed: the failed ones of a failed job, the one an undecided job names, and a
    /// failed run that no job asks for.
    public List<GroupRun> against() {
        return Stream.concat(jobs.stream().flatMap(Decision::against),
                             noJob.stream().filter(run -> run.effect() == Effect.FAILED).map(NoJob::run))
                     .toList();
    }

    private static Stream<GroupRun> against(Judged job) {
        return switch (job.state()) {
            case State.Failed _ -> job.runs().stream().filter(run -> hasFailedTest(run) || isProductRed(run));
            case State.Undecided _, State.Repeat _ -> Stream.of(named(job.runs()));
            case State.NotSent _, State.Open _, State.Passed _ -> Stream.empty();
        };
    }

    private static GroupRun named(List<GroupRun> runs) {
        return Option.from(runs.stream().filter(GroupRun::unreadable).findFirst()).or(runs::getLast);
    }

    private static boolean any(List<NoJob> noJob, Effect effect) {
        return noJob.stream()
                    .anyMatch(run -> run.effect() == effect);
    }

    private static boolean allPassed(List<Judged> jobs) {
        return jobs.stream()
                   .allMatch(job -> job.state() instanceof State.Passed);
    }

    private static boolean anyHasTests(List<Judged> jobs) {
        return jobs.stream()
                   .anyMatch(job -> TestsRan.counts(job.required()));
    }

    private static Judged stated(Matching.Job job, int repeatsAllowed) {
        return settled(job).map(state -> without(job, state))
                      .orElse(() -> passed(job))
                      .or(() -> without(job,
                                        unpassed(job, repeatsAllowed)));
    }

    private static Judged without(Matching.Job job, State state) {
        return Judged.judged(job.required(), state, job.runs(), List.of());
    }

    private static Option<State> settled(Matching.Job job) {
        return failed(job).orElse(() -> open(job))
                     .orElse(() -> notSent(job))
                     .orElse(() -> unreadable(job));
    }

    private static Option<State> failed(Matching.Job job) {
        return first(job, Decision::hasFailedTest).map(run -> State.failed("a test failed in " + run.ticket()))
                    .orElse(() -> first(job, Decision::isProductRed).map(run -> State.failed("the build failed in " + run.ticket())));
    }

    private static Option<State> open(Matching.Job job) {
        return first(job, Decision::isUnfinished).map(_ -> State.open());
    }

    private static Option<State> notSent(Matching.Job job) {
        return job.runs()
                  .isEmpty()
               ? Option.some(State.notSent())
               : Option.none();
    }

    private static Option<State> unreadable(Matching.Job job) {
        return first(job, GroupRun::unreadable).map(run -> State.undecided(run.ticket() + " could not be read"));
    }

    private static Option<GroupRun> first(Matching.Job job, Predicate<GroupRun> applies) {
        return Option.from(job.runs().stream().filter(applies).findFirst());
    }

    /// The verdict alone says it (a run without a record), or the record names one.
    private static boolean hasFailedTest(GroupRun run) {
        return saysTestsFailed(run) || run.record()
                                          .map(Decision::namesFailedTest)
                                          .or(false);
    }

    private static boolean saysTestsFailed(GroupRun run) {
        return run.verdict()
                  .filter(verdict -> verdict instanceof Verdict.Failed failed && failed.kind() == FailureKind.TESTS)
                  .isPresent();
    }

    private static boolean namesFailedTest(TicketRecord record) {
        return record.counts()
                     .failed() > 0 || !record.summary()
                                             .failures()
                                             .isEmpty() || record.summary()
                                                                 .failuresTotal() > 0 || record.summary()
                                                                                               .modules()
                                                                                               .stream()
                                                                                               .map(ModuleCount::failed)
                                                                                               .anyMatch(failed -> failed > 0);
    }

    private static boolean isUnfinished(GroupRun run) {
        return ! run.unreadable() && run.verdict()
                                        .map(Decision::isUnfinished)
                                        .or(true);
    }

    private static boolean isUnfinished(Verdict verdict) {
        return verdict instanceof Verdict.Running || verdict instanceof Verdict.Overdue;
    }

    private static boolean isProductRed(GroupRun run) {
        return ! isEmptyRun(run) && cause(run).filter(TicketCause.PRODUCT::equals)
                                         .isPresent();
    }

    private static boolean isEmptyRun(GroupRun run) {
        return run.verdict()
                  .filter(verdict -> verdict instanceof Verdict.Empty)
                  .isPresent();
    }

    private static boolean isPassedRun(GroupRun run) {
        return run.verdict()
                  .filter(verdict -> verdict instanceof Verdict.Passed)
                  .isPresent();
    }

    private static Option<TicketCause> cause(GroupRun run) {
        return run.record()
                  .flatMap(record -> run.verdict()
                                        .map(verdict -> CauseTable.cause(record, verdict)));
    }

    /// The first passed run that ran its tests makes the job passed. A run without a spec matches every job, so it can block or
    /// fail one and never passes it: nothing says it built what the job asks.
    private static Option<Judged> passed(Matching.Job job) {
        return Option.from(job.runs()
                              .stream()
                              .filter(Decision::isPassedRun)
                              .filter(Decision::saysWhatWasBuilt)
                              .flatMap(run -> testsRan(job.required(),
                                                       run).stream())
                              .filter(ran -> ran.blockers()
                                                .isEmpty())
                              .findFirst()).map(ran -> Judged.judged(job.required(),
                                                                     State.passed(),
                                                                     job.runs(),
                                                                     ran.remarks()));
    }

    private static boolean saysWhatWasBuilt(GroupRun run) {
        return run.spec()
                  .isPresent();
    }

    private static Option<TestsRan> testsRan(Plan.Required required, GroupRun run) {
        return run.record()
                  .map(record -> TestsRan.of(required, record));
    }

    private static State unpassed(Matching.Job job, int repeatsAllowed) {
        var last = job.runs().getLast();

        return repeatMemory(last,
                            job.required().job()).filter(_ -> spent(job.runs()) <= repeatsAllowed)
                           .map(State::repeat)
                           .or(() -> State.undecided(reason(job.required(),
                                                            last)));
    }

    private static Option<Integer> repeatMemory(GroupRun run, Plan.Job job) {
        var memory = memory(run, job);

        return cause(run).flatMap(cause -> repeatMemory(cause, memory));
    }

    private static int memory(GroupRun run, Plan.Job job) {
        return run.spec()
                  .flatMap(Spec::memGiB)
                  .or(job.memoryGiB());
    }

    private static Option<Integer> stepAbove(int memory) {
        return Option.from(MEMORY_STEPS.stream().filter(step -> step > memory).findFirst());
    }

    /// A lost host or a lost archive is repeated as it was, a build over its own memory limit one step higher. What the
    /// controller books again by itself is not repeated here.
    private static Option<Integer> repeatMemory(TicketCause cause, int memory) {
        return switch (cause) {
            case OOM_OWN -> stepAbove(memory);
            case OOM, ARCHIVE_FAILED -> Option.some(memory);
            case DEPS_TRANSFER, DOCKER_RESTART, ORPHANED, NO_OUTPUT, DISK -> Option.none();
            case HOST_SILENT, REFUSED, CANCELLED, EXPIRED, KILLED, TIMEOUT, OOM_JVM, BOOTSTRAP, DOCKER_UNAVAILABLE, DOCKER_PROBE_INFRA, DEPS_UNRESOLVED, UNDECIDED, PRODUCT, NONE -> Option.none();
        };
    }

    /// The attempts used up: the runs seen, and every replaced run the list hides behind its replacement.
    private static int spent(List<GroupRun> runs) {
        var seen = runs.stream().map(GroupRun::ticket).toList();
        var hidden = runs.stream()
                         .flatMap(run -> run.original()
                                            .stream())
                         .filter(original -> !seen.contains(original))
                         .count();

        return runs.size() + (int) hidden;
    }

    private static String reason(Plan.Required required, GroupRun run) {
        return run.ticket()
             + ": " + Stream.concat(run.verdict().map(Verdict::text).stream(),
                                    details(required, run))
                            .collect(Collectors.joining(", "));
    }

    private static Stream<String> details(Plan.Required required, GroupRun run) {
        if (isPassedRun(run) && !saysWhatWasBuilt(run)) {
            return Stream.of("the controller did not say what was built");
        }

        if (isPassedRun(run)) {
            return testsRan(required, run).map(TestsRan::blockers)
                           .or(List.of("no record"))
                           .stream();
        }

        return run.record()
                  .map(record -> withFirstError(run, record))
                  .or(Stream.of("no record"));
    }

    private static Stream<String> withFirstError(GroupRun run, TicketRecord record) {
        return cause(run).stream()
                    .flatMap(cause -> named(cause, record));
    }

    private static Stream<String> named(TicketCause cause, TicketRecord record) {
        return cause == TicketCause.BOOTSTRAP || cause == TicketCause.DEPS_UNRESOLVED
               ? Stream.of(cause.text(),
                           record.summary().firstError())
               : Stream.of(cause.text());
    }
}

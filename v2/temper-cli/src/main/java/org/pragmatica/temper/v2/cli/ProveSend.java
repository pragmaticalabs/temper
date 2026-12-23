package org.pragmatica.temper.v2.cli;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.prove.CheckText;
import org.pragmatica.temper.v2.cli.prove.Decision;
import org.pragmatica.temper.v2.cli.prove.GroupRun;
import org.pragmatica.temper.v2.cli.prove.Matching;
import org.pragmatica.temper.v2.cli.prove.ProofText;
import org.pragmatica.temper.v2.cli.prove.Proving;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.spec.RawSpec;


/// The sending form of `temper prove` (#553): read the group, decide, send what is missing or to be repeated, sleep, again.
/// Nothing is kept between two commands: a CLI that was killed starts with the next round.
///
/// A job is sent only when two reads, `SECOND_READ_AFTER` apart, both say it is due; every sent run is read back before the
/// next is sent; after the first failure nothing is sent, and the jobs that run are followed to their end.
///
/// `--again` sends once more the jobs that are undecided at the first read, each once by hand over all commands.
public sealed interface ProveSend {
    Duration ROUND = Duration.ofSeconds(60);
    /// MARKED GUESS.
    int DEFAULT_WAIT_MINUTES = 240;

    /// What the command line asked for.
    record Order(String directory, String base, String lane, Duration limit, boolean again) {
        public static Order order(String directory, String base, String lane, Duration limit, boolean again) {
            return new Order(directory, base, lane, limit, again);
        }
    }

    static Cli.Answer send(Proving proving, String repo, Order order, Env env) {
        return ProofText.noTest(proving)
                        .map(why -> Cli.Answer.answer(ProveVerb.NO_TEST, "no test is selected: " + why + "\n", ""))
                        .or(() -> bundled(proving, repo, order, env).fold(ProveVerb::refused,
                                                                          bundle -> Session.session(proving,
                                                                                                    repo,
                                                                                                    order,
                                                                                                    bundle,
                                                                                                    env).follow()));
    }

    /// Made before the first read, so that a tree with changes or another head is refused with nothing sent.
    private static Result<Sources.Bundle> bundled(Proving proving, String repo, Order order, Env env) {
        return env.sources()
                  .bundle(order.directory(),
                          order.base(),
                          repo)
                  .flatMap(SubmitVerbs::withinCap)
                  .filter(Refusal.usage("prove: a sent job builds the checked-out commit, and --head is not it"),
                          bundle -> bundle.head()
                                          .equals(proving.commit()));
    }

    /// One read of the group and what it decides.
    record Reading(Matching matching, Decision decision) {
        public static Reading reading(Matching matching, Decision decision) {
            return new Reading(matching, decision);
        }

        /// A run that no job asks for, or one that does not say what was built, is not a job's run.
        boolean hasNoRun() {
            return matching.jobs()
                           .stream()
                           .flatMap(job -> job.runs()
                                              .stream())
                           .allMatch(run -> run.spec()
                                               .isEmpty());
        }
    }

    /// A job to send, with the state that says so; a second read must say the same.
    record Due(int index, Decision.State state) {
        public static Due due(int index, Decision.State state) {
            return new Due(index, state);
        }
    }

    /// A ticket the controller took and that was not read back yet.
    record Pending(int index, String ticket, boolean dedup) {
        public static Pending pending(int index, String ticket, boolean dedup) {
            return new Pending(index, ticket, dedup);
        }
    }

    /// What one command remembers: the last decision, the first that said failed, the unchecked ticket, the uploaded bundle,
    /// whether the lost controller was spoken of, and the jobs to send again by hand, chosen at the first read.
    record Memory(Slot<Option<Decision>> last,
                  Slot<Option<Decision>> failed,
                  Slot<Option<Pending>> pending,
                  Slot<Option<String>> blob,
                  Slot<Boolean> saidLost,
                  Slot<Option<Set<Integer>>> again) {
        static Memory memory() {
            return new Memory(Slot.slot(Option.none()),
                              Slot.slot(Option.none()),
                              Slot.slot(Option.none()),
                              Slot.slot(Option.none()),
                              Slot.slot(false),
                              Slot.slot(Option.none()));
        }
    }

    /// A sent run that is not in the group as it was sent.
    record SelfCheck(String ticket, String message) implements Cause {
        public static SelfCheck selfCheck(String ticket, String finding) {
            return new SelfCheck(ticket, "prove: ticket " + ticket + finding + "; nothing more is sent");
        }

        @Override
        public Option<Cause> source() {
            return Option.none();
        }
    }

    record Session(Proving proving,
                   String repo,
                   Order order,
                   Sources.Bundle bundle,
                   Instant deadline,
                   Env env,
                   Memory memory) {
        public static Session session(Proving proving, String repo, Order order, Sources.Bundle bundle, Env env) {
            return new Session(proving,
                               repo,
                               order,
                               bundle,
                               env.clock().instant().plus(order.limit()),
                               env,
                               Memory.memory());
        }

        Cli.Answer follow() {
            var ended = round();

            while (ended.isEmpty()) {
                env.sleeper().sleep(ROUND);
                ended = round();
            }

            return ended.or(this::expired);
        }

        /// One round: nothing when another is needed.
        private Option<Cli.Answer> round() {
            if (!env.clock().instant().isBefore(deadline)) {
                return Option.some(expired());
            }

            return read().flatMap(this::checked)
                       .flatMap(this::acted)
                       .fold(this::stopped, ended -> ended);
        }

        private Result<Option<Cli.Answer>> acted(Reading seen) {
            if (memory.failed().get().isEmpty() && seen.decision().outcome() == Decision.Outcome.UNDECIDED) {
                return secondRead().map(this::stillUndecided);
            }

            return finished(seen.decision())
                   ? Result.success(Option.some(ending(seen.decision())))
                   : sendDue(seen).map(_ -> Option.none());
        }

        private boolean finished(Decision decision) {
            return memory.failed()
                         .get()
                         .isPresent()
                   ? decision.running()
                             .isEmpty()
                   : decision.outcome() == Decision.Outcome.PASSED;
        }

        /// No ending with undecided on one read: the list may miss a run that was just replaced.
        private Option<Cli.Answer> stillUndecided(Reading again) {
            return again.decision()
                        .outcome() == Decision.Outcome.UNDECIDED || finished(again.decision())
                   ? Option.some(ending(again.decision()))
                   : Option.none();
        }

        private Result<Reading> secondRead() {
            env.sleeper().sleep(ProveVerb.SECOND_READ_AFTER);

            return read().flatMap(this::checked);
        }

        private Result<Reading> read() {
            return ProveVerb.matched(proving, repo, env).map(matching -> observed(Reading.reading(matching,
                                                                                                  Decision.decide(matching,
                                                                                                                  ProveVerb.REPEATS,
                                                                                                                  again(matching)))));
        }

        /// Only the jobs undecided when the command starts were seen by the person who asked.
        private Set<Integer> again(Matching matching) {
            return memory.again()
                         .get()
                         .or(() -> chosen(order.again()
                                          ? Decision.again(matching)
                                          : Set.of()));
        }

        private Set<Integer> chosen(Set<Integer> jobs) {
            memory.again().set(Option.some(jobs));
            if (order.again()) {
                env.progress()
                   .say(jobs.isEmpty()
                        ? "--again: no undecided job may be sent again"
                        : "--again: job " + numbers(jobs) + " may be sent once more");
            }

            return jobs;
        }

        private static String numbers(Set<Integer> jobs) {
            return jobs.stream()
                       .sorted()
                       .map(index -> String.valueOf(index + 1))
                       .collect(Collectors.joining(", "));
        }

        /// The first failure is kept, whatever a later read shows, and said at once.
        private Reading observed(Reading reading) {
            var decision = reading.decision();

            memory.last().set(Option.some(decision));
            if (decision.outcome() == Decision.Outcome.FAILED && memory.failed().get().isEmpty()) {
                memory.failed().set(Option.some(decision));
                env.progress()
                   .say("FAILED, nothing more is sent; jobs that run are followed:\n" + CheckText.checkText(proving,
                                                                                                            decision));
            }

            return reading;
        }

        private Result<Reading> sendDue(Reading seen) {
            var due = memory.failed().get().isEmpty()
                      ? due(seen.decision())
                      : List.<Due> of();

            if (due.isEmpty()) {
                return Result.success(seen);
            }

            return allowed(seen).flatMap(_ -> secondRead())
                          .flatMap(again -> sendEach(due, again));
        }

        /// A base that moved under a module the jobs build is refused only while the group is empty: once jobs exist, the
        /// approved rule for a moving base holds.
        private Result<Reading> allowed(Reading seen) {
            if (memory.blob().get().isEmpty() && seen.hasNoRun() && !proving.baseMoved().isEmpty()) {
                return Refusal.usage("prove: the base moved under modules the jobs build; merge or rebase first: " + ProofText.modules(proving.baseMoved())).result();
            }

            return Result.success(seen);
        }

        private static List<Due> due(Decision decision) {
            return IntStream.range(0,
                                   decision.jobs().size())
                            .mapToObj(index -> Due.due(index,
                                                       decision.jobs().get(index).state()))
                            .filter(job -> job.state() instanceof Decision.State.NotSent || job.state() instanceof Decision.State.Repeat)
                            .toList();
        }

        private Result<Reading> sendEach(List<Due> due, Reading first) {
            var latest = Result.success(first);

            for (var job : due) {
                latest = latest.flatMap(now -> sendIfDue(job, now));
            }

            return latest;
        }

        private Result<Reading> sendIfDue(Due job, Reading now) {
            var stillDue = memory.failed().get().isEmpty() && now.decision()
                                                                 .jobs()
                                                                 .get(job.index())
                                                                 .state()
                                                                 .equals(job.state());

            return stillDue
                   ? sent(job).flatMap(_ -> read())
                         .flatMap(this::checked)
                   : Result.success(now);
        }

        /// A submit whose answer is lost is not sent again here: the next round reads the group first.
        private Result<Unit> sent(Due job) {
            return blob().flatMap(blob -> spec(job).flatMap(spec -> env.codec()
                                                                       .write(SubmitRequest.submitRequest(ProveVerb.LANE + proving.commit(),
                                                                                                          spec,
                                                                                                          blob,
                                                                                                          Option.none(),
                                                                                                          Option.some(order.lane())))))
                       .flatMap(env.wire()::submit)
                       .flatMap(env.codec()::read)
                       .map(answer -> noted(job, answer));
        }

        private Result<String> blob() {
            return memory.blob()
                         .get()
                         .map(Result::success)
                         .or(() -> SubmitVerbs.uploaded(bundle, env).map(this::kept));
        }

        private String kept(String blob) {
            memory.blob().set(Option.some(blob));

            return blob;
        }

        /// Reuse is off (`--fresh`): a sent run is a run of this lane, not an old one of another.
        private Result<RawSpec> spec(Due job) {
            var required = proving.plan().required().get(job.index()).job();
            var memoryGiB = job.state() instanceof Decision.State.Repeat repeat
                            ? repeat.memoryGiB()
                            : required.memoryGiB();

            return SubmitVerbs.buildSpec(Stream.concat(Stream.of("--fresh"),
                                                       Matching.submitted(required, memoryGiB).stream())
                                               .toList(),
                                         repo,
                                         proving.commit());
        }

        private Unit noted(Due job, SubmitAnswer answer) {
            memory.pending().set(Option.some(Pending.pending(job.index(), answer.id(), answer.dedup())));

            return env.progress()
                      .say("sent job " + (job.index() + 1) + " as " + answer.id() + ", parent " + order.lane());
        }

        /// The self-check of a sent run: listed, in its job, and carrying the parent. A run that fails it stops the command,
        /// because the same would be sent again.
        private Result<Reading> checked(Reading reading) {
            return memory.pending()
                         .get()
                         .map(pending -> found(reading, pending).map(run -> judged(reading, pending, run))
                                              .or(() -> secondLook(pending)))
                         .or(() -> Result.success(reading));
        }

        private Result<Reading> secondLook(Pending pending) {
            env.sleeper().sleep(ProveVerb.SECOND_READ_AFTER);

            return read().flatMap(again -> found(again, pending).map(run -> judged(again, pending, run))
                                                .or(() -> absent(again, pending).result()));
        }

        private static Option<GroupRun> found(Reading reading, Pending pending) {
            return Option.from(reading.matching()
                                      .jobs()
                                      .get(pending.index())
                                      .runs()
                                      .stream()
                                      .filter(run -> isTicket(run,
                                                              pending.ticket()))
                                      .findFirst());
        }

        private static boolean isTicket(GroupRun run, String ticket) {
            return run.ticket()
                      .equals(ticket) || run.original()
                                            .filter(ticket::equals)
                                            .isPresent();
        }

        /// A deduplicated answer names a ticket that another command sent, under its own parent. A row that cannot be read
        /// shows no parent; its job is undecided and is not sent again.
        private Result<Reading> judged(Reading reading, Pending pending, GroupRun run) {
            var carried = run.unreadable() || (pending.dedup()
                                               ? run.parent().isPresent()
                                               : run.parent().filter(order.lane()::equals).isPresent());

            if (!carried) {
                return SelfCheck.selfCheck(pending.ticket(),
                                           " does not carry the parent lane " + order.lane()
                                          + ": the controller does not keep it")
                                .result();
            }

            memory.pending().set(Option.none());

            return Result.success(reading);
        }

        private Cause absent(Reading reading, Pending pending) {
            var unmatched = reading.matching()
                                   .unmatched()
                                   .stream()
                                   .anyMatch(other -> isTicket(other.run(),
                                                               pending.ticket()));

            return SelfCheck.selfCheck(pending.ticket(),
                                       (unmatched
                                        ? " does not match the job it was sent for"
                                        : " was sent and is not in the group"));
        }

        /// An unreachable controller is tried again; anything else ends the command. A failure already seen stays the answer.
        private Option<Cli.Answer> stopped(Cause cause) {
            if (cause instanceof ReadFailure failure && failure.heals()) {
                if (!memory.saidLost().get()) {
                    memory.saidLost().set(true);
                    env.progress().say(failure.message() + "; trying again until --wait ends");
                }

                return Option.none();
            }

            return Option.some(memory.failed()
                                     .get()
                                     .map(seen -> Cli.Answer.answer(ProveVerb.FAILED,
                                                                    CheckText.checkText(proving, seen),
                                                                    cause.message() + "\n"))
                                     .or(() -> ended(cause)));
        }

        /// MARKED GUESS: a failed self-check exits as undecided, since the sent run goes on; anything else is a refusal.
        private Cli.Answer ended(Cause cause) {
            return cause instanceof SelfCheck
                   ? Cli.Answer.answer(ProveVerb.UNDECIDED, undecided(), cause.message() + "\n")
                   : ProveVerb.refused(cause);
        }

        private String undecided() {
            return "UNDECIDED " + proving.commit() + "\n";
        }

        /// The verdict of the last read, or of the first failed one when the last no longer shows it.
        private Cli.Answer ending(Decision decision) {
            var shown = decision.outcome() == Decision.Outcome.FAILED
                        ? decision
                        : memory.failed().get().or(decision);

            return Cli.Answer.answer(ProveVerb.code(shown.outcome()),
                                     CheckText.checkText(proving, shown),
                                     "");
        }

        private Cli.Answer expired() {
            return memory.last()
                         .get()
                         .map(this::unfinished)
                         .or(() -> Cli.Answer.answer(ProveVerb.UNDECIDED,
                                                     undecided(),
                                                     "the controller was not read within --wait\n"));
        }

        private Cli.Answer unfinished(Decision decision) {
            var answer = ending(decision);
            var running = decision.running().isEmpty()
                          ? "no run of a job is running"
                          : "the jobs go on, they are not cancelled; still running: " + String.join(" ",
                                                                                                    decision.running());

            return Cli.Answer.answer(answer.code(), answer.out(), "--wait ended; " + running + "\n");
        }
    }

    record unused() implements ProveSend {}
}

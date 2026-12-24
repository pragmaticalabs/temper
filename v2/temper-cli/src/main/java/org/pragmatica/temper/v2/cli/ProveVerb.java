package org.pragmatica.temper.v2.cli;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.parse.Number;
import org.pragmatica.temper.v2.cli.prove.CheckText;
import org.pragmatica.temper.v2.cli.prove.Decision;
import org.pragmatica.temper.v2.cli.prove.Matching;
import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.temper.v2.cli.prove.ProofText;
import org.pragmatica.temper.v2.cli.prove.Proving;


/// `temper prove <dir> --plan|--check [--base REF] [--head REF]` (temper#553). `--plan` prints what proving the commit takes and
/// sends nothing, so it needs no controller and no key: exit 0 when there are tests to run, 20 when none is selected. `--check`
/// reads the commit's lane `prove-<sha>` and prints the verdict; it sends and writes nothing: exit 0 PASSED, 10 FAILED, 20
/// UNDECIDED. A refusal is 2; in `--check` a controller that cannot be read is `Cli.failed`'s code, never one of 0, 10 and 20. In
/// the sending form everything that stops it before a verdict is 2, but for a sent run that is not found as it was sent: 20.
public sealed interface ProveVerb {
    int REFUSED = 2;
    int PASSED = 0;
    int FAILED = 10;
    int UNDECIDED = 20;
    int NO_TEST = UNDECIDED;
    int REPEATS = 1;
    Duration SECOND_READ_AFTER = Duration.ofSeconds(10);
    String LANE = "prove-";
    String BASE = "origin/HEAD";

    String SYNOPSIS = "usage: temper prove <dir> [--plan | --check] [--base REF] [--head REF]; without --plan or --check it sends: --lane L [--wait MIN] [--again]";

    static Cli.Answer run(List<String> args, Result<Env> env, ProofSources proofs) {
        return Flags.parse(args,
                           Set.of("--base", "--head", "--lane", "--wait"),
                           Set.of("--plan", "--check", "--again"))
                    .flatMap(flags -> proved(flags, env, proofs))
                    .fold(ProveVerb::refused, answer -> answer);
    }

    private static Result<Cli.Answer> proved(Flags flags, Result<Env> env, ProofSources proofs) {
        if (flags.positional().size() != 1 || flags.has("--plan") && flags.has("--check")) {
            return Refusal.usage(SYNOPSIS).result();
        }

        return flags.has("--plan") || flags.has("--check")
               ? reading(flags, env, proofs)
               : sending(flags, env, proofs);
    }

    private static Result<Cli.Answer> reading(Flags flags, Result<Env> env, ProofSources proofs) {
        if (flags.value("--lane").isPresent() || flags.value("--wait").isPresent() || flags.has("--again")) {
            return Refusal.usage("prove: --lane, --wait and --again belong to the sending form; " + SYNOPSIS).result();
        }

        var directory = flags.positional().getFirst();
        var base = flags.value("--base").or(BASE);
        var read = proofs.read(directory,
                               base,
                               flags.value("--head").or("HEAD"));

        return flags.has("--plan")
               ? read.map(proving -> planned(proving, directory, base))
               : read.flatMap(proving -> checkable(proving, env));
    }

    private static Result<Cli.Answer> sending(Flags flags, Result<Env> env, ProofSources proofs) {
        var directory = flags.positional().getFirst();
        var base = flags.value("--base").or(BASE);
        var head = flags.value("--head").or("HEAD");

        return lane(flags).flatMap(lane -> waiting(flags).map(limit -> ProveSend.Order.order(directory,
                                                                                             base,
                                                                                             lane,
                                                                                             limit,
                                                                                             flags.has("--again"))))
                   .flatMap(order -> proofs.read(directory, base, head)
                                           .flatMap(proving -> sent(proving, order, env)));
    }

    private static Result<String> lane(Flags flags) {
        return flags.value("--lane")
                    .filter(lane -> !lane.isBlank())
                    .toResult(Refusal.usage("prove: sending needs --lane, the lane the jobs are sent for; " + SYNOPSIS));
    }

    private static Result<Duration> waiting(Flags flags) {
        return flags.value("--wait")
                    .map(ProveVerb::minutes)
                    .or(Result.success(Duration.ofMinutes(ProveSend.DEFAULT_WAIT_MINUTES)));
    }

    private static Result<Duration> minutes(String text) {
        return Number.parseInt(text)
                     .filter(Refusal.usage("prove: --wait takes minutes above zero, not " + text),
                             minutes -> minutes > 0)
                     .map(Duration::ofMinutes);
    }

    private static Result<Cli.Answer> sent(Proving proving, ProveSend.Order order, Result<Env> env) {
        return proving.repository()
                      .toResult(Refusal.usage("prove: sending needs an origin remote that names owner/repo"))
                      .map(repo -> env.fold(ProveVerb::refused,
                                            present -> ProveSend.send(proving, repo, order, present)));
    }

    private static Result<Cli.Answer> checkable(Proving proving, Result<Env> env) {
        return proving.repository()
                      .toResult(Refusal.usage("prove: --check needs an origin remote that names owner/repo"))
                      .map(repo -> env.fold(Cli::failed,
                                            present -> checked(proving, repo, present)));
    }

    private static Cli.Answer checked(Proving proving, String repo, Env env) {
        return matched(proving, repo, env).flatMap(first -> settled(first, proving, repo, env))
                      .fold(Cli::failed,
                            matching -> verdict(proving, matching));
    }

    /// The lane is read once; only a job with no run at all is waited for, once, since its ticket may be on the way.
    private static Result<Matching> settled(Matching first, Proving proving, String repo, Env env) {
        if (!awaitsAJob(Decision.decide(first, REPEATS))) {
            return Result.success(first);
        }

        env.sleeper().sleep(SECOND_READ_AFTER);

        return matched(proving, repo, env);
    }

    private static boolean awaitsAJob(Decision decision) {
        return decision.outcome() == Decision.Outcome.OPEN && decision.jobs()
                                                                      .stream()
                                                                      .anyMatch(job -> job.state() instanceof Decision.State.NotSent);
    }

    static Result<Matching> matched(Proving proving, String repo, Env env) {
        return env.wire()
                  .lane(LANE + proving.commit())
                  .flatMap(env.codec()::group)
                  .flatMap(runs -> Matching.matched(proving.plan().required(),
                                                    runs,
                                                    repo,
                                                    proving.commit()));
    }

    private static Cli.Answer verdict(Proving proving, Matching matching) {
        var decision = Decision.decide(matching, REPEATS);

        return Cli.Answer.answer(code(decision.outcome()), CheckText.checkText(proving, decision), "");
    }

    static int code(Decision.Outcome outcome) {
        return switch (outcome) {
            case PASSED -> PASSED;
            case FAILED -> FAILED;
            case OPEN, UNDECIDED -> UNDECIDED;
        };
    }

    private static Cli.Answer planned(Proving proving, String directory, String base) {
        var text = ProofText.proofText(proving, directory, base);

        return ProofText.noTest(proving)
                        .map(why -> Cli.Answer.answer(NO_TEST, text + "no test is selected: " + why + "\n", ""))
                        .or(() -> Cli.Answer.answer(0, text, ""));
    }

    static Cli.Answer refused(Cause cause) {
        return Cli.Answer.answer(REFUSED, "", cause.message() + "\n");
    }

    record unused() implements ProveVerb {}
}

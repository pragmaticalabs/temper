package org.pragmatica.temper.v2.cli;

import java.util.List;

import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.wait.ReadFailure;
import org.pragmatica.temper.v2.protocol.wait.ExitCodes;


/// The CLI's one entry (D:1343-1347): the arguments and what the verbs run on in, the exit code and the two texts out;
/// `adapter.Main` builds the environment, prints the texts and exits. Every verb of S5 is dispatched here. `build`, `mutate`, `exec` and `script` bundle, upload and submit
/// (`SubmitVerbs`); `log` reads the log route (`LogVerb`), `reports` and `fetch` the reports route (`ReportsVerbs`, `FetchVerb`); `prove --plan` reads a repository and nothing else, `prove --check` also the commit's lane (`ProveVerb`); the rest read or act on the controller route their file names.
public sealed interface Cli {
    String VERSION = "0.1.0-SNAPSHOT";
    int USAGE = ExitCodes.USAGE;

    String SYNOPSIS = "usage: temper <build|mutate|exec|script|wait|show|log|reports|fetch|cancel|queue|hosts|alarms|lane|admin|builder|prove> [args] | --version";

    /// What `--wait` does, said where the verbs are listed.
    String WAIT = "--wait <min> (build, mutate, exec, script): waits for the result and exits with it (0 = passed); min counts the time in the queue too";

    /// What `--exclusive` costs, said where the verbs are listed.
    String EXCLUSIVE = "--exclusive (build, mutate, exec, script): the job runs alone; it starts only on a host with no other job, so behind a full queue it can wait for hours";

    /// What a small build is booked at, said where the verbs are listed.
    String MEM_REASON = "--mem-reason \"<why>\" (build): a test-compile, or a build of 1 to 3 --tests classes outside ember, each with -pl, is booked at 4 GiB unless it is given";

    /// What a run answers: the exit code (§10.2), the text for stdout and the text for stderr.
    record Answer(int code, String out, String err) {
        public static Answer answer(int code, String out, String err) {
            return new Answer(code, out, err);
        }
    }

    /// A run with no controller configured: the verbs that need one refuse, `--version` and usage answer.
    static Answer run(List<String> args) {
        return run(args, Refusal.usage("no controller is configured").<Env> result());
    }

    static Answer run(List<String> args, Result<Env> env) {
        return run(args, env, Fallback.NONE);
    }

    /// The same run with what a `wait` that has no environment leaves its result file with (L1: the result file is the contract
    /// of every exit of `wait` given `--result`).
    static Answer run(List<String> args, Result<Env> env, Fallback fallback) {
        return run(args,
                   env,
                   fallback,
                   (_, _, _) -> Refusal.usage("prove: no repository reader is configured").result());
    }

    /// The same run with what `prove` reads a repository through: it needs no controller, so it does not come with `Env`.
    static Answer run(List<String> args, Result<Env> env, Fallback fallback, ProofSources proofs) {
        return args.isEmpty()
               ? usage(SYNOPSIS + "\n" + EXCLUSIVE + "\n" + MEM_REASON + "\n" + WAIT + "\nwait, " + WaitVerb.SUBAGENTS)
               : dispatch(args.getFirst(),
                          args.subList(1, args.size()),
                          env,
                          fallback,
                          proofs);
    }

    private static Answer dispatch(String verb,
                                   List<String> rest,
                                   Result<Env> env,
                                   Fallback fallback,
                                   ProofSources proofs) {
        return switch (verb) {
            case "--version" -> Answer.answer(0, VERSION + "\n", "");
            case "wait" -> env.fold(cause -> WaitVerb.refused(rest, cause, fallback.results(), fallback.clock()),
                                    wired -> WaitVerb.run(rest, wired));
            case "show" -> using(env, wired -> PlainVerbs.show(rest, wired));
            case "queue" -> using(env, wired -> PlainVerbs.queue(rest, wired));
            case "hosts" -> using(env, wired -> PlainVerbs.hosts(rest, wired));
            case "alarms" -> using(env, wired -> PlainVerbs.alarms(rest, wired));
            case "lane" -> using(env, wired -> PlainVerbs.lane(rest, wired));
            case "cancel" -> using(env, wired -> PlainVerbs.cancel(rest, wired));
            case "admin" -> using(env, wired -> PlainVerbs.admin(rest, wired));
            case "builder" -> using(env, wired -> BuilderVerb.run(rest, wired));
            case "build" -> using(env, wired -> SubmitVerbs.build(rest, wired));
            case "mutate" -> using(env, wired -> SubmitVerbs.mutate(rest, wired));
            case "exec" -> using(env, wired -> SubmitVerbs.exec(rest, wired));
            case "script" -> using(env, wired -> SubmitVerbs.script(rest, wired));
            case "log" -> using(env, wired -> LogVerb.run(rest, wired));
            case "reports" -> using(env, wired -> ReportsVerbs.reports(rest, wired));
            case "fetch" -> using(env, wired -> FetchVerb.fetch(rest, wired));
            case "prove" -> ProveVerb.run(rest, env, proofs);
            default -> usage("unknown verb: " + verb + " (" + SYNOPSIS + ")");
        };
    }

    private static Answer using(Result<Env> env, Fn1<Answer, Env> verb) {
        return env.fold(Cli::failed, verb::apply);
    }

    /// The exit code a failure ends a verb on: a `ReadFailure` and a `Refusal` carry their own, anything else is usage (30).
    static Answer failed(Cause cause) {
        return switch (cause) {
            case ReadFailure failure -> Answer.answer(failure.code(), "", failure.message() + "\n");
            case Refusal refusal -> Answer.answer(refusal.code(), "", refusal.message() + "\n");
            default -> usage(cause.message());
        };
    }

    private static Answer usage(String reason) {
        return Answer.answer(USAGE, "", reason + "\n");
    }

    record unused() implements Cli {}
}

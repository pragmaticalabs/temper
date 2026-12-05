package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.function.Supplier;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.gate.Gateway;


/// The CLI's one pure entry (D:1343-1347): the arguments in, the exit code and the two texts out; `adapter.Main` only prints them
/// and exits. WP1 serves `--version` and refuses everything else with usage (30); the verbs arrive in later work packages.
public sealed interface Cli {
    String VERSION = "0.1.0-SNAPSHOT";
    int USAGE = 30;

    /// What a run answers: the exit code (§10.2), the text for stdout and the text for stderr.
    record Answer(int code, String out, String err) {
        public static Answer answer(int code, String out, String err) {
            return new Answer(code, out, err);
        }
    }

    /// STUB (red): the gate verbs are not dispatched yet; the gateway is only asked for by a verb that needs it.
    static Answer run(List<String> args, Supplier<Result<Gateway>> gateway) {
        return run(args);
    }

    static Answer run(List<String> args) {
        return args.isEmpty()
               ? usage("usage: temper <verb> [args] | --version")
               : dispatch(args.getFirst());
    }

    private static Answer dispatch(String verb) {
        return switch (verb) {
            case "--version" -> Answer.answer(0, VERSION + "\n", "");
            default -> usage("unknown verb: " + verb + " (usage: temper <verb> [args] | --version)");
        };
    }

    private static Answer usage(String reason) {
        return Answer.answer(USAGE, "", reason + "\n");
    }

    record unused() implements Cli {}
}

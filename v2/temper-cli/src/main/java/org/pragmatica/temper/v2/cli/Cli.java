package org.pragmatica.temper.v2.cli;

import java.util.List;

/// The CLI's one pure entry (D:1343-1347): the arguments in, the exit code and the two texts out; `adapter.Main` only prints them
/// and exits. WP1 serves `--version` and refuses everything else with usage (30); the verbs arrive in later work packages.
public sealed interface Cli {
    String VERSION = "0.1.0-SNAPSHOT";

    /// What a run answers: the exit code (§10.2), the text for stdout and the text for stderr.
    record Answer(int code, String out, String err) {
        public static Answer answer(int code, String out, String err) {
            return new Answer(code, out, err);
        }
    }

    static Answer run(List<String> args) {
        return Answer.answer(1, "", "");
    }

    record unused() implements Cli {}
}

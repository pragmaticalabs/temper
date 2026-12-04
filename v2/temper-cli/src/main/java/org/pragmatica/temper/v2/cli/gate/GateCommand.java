package org.pragmatica.temper.v2.cli.gate;

import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.github.GitHub;


/// `temper gate <pr> <sha>`: reads GitHub and the controller, then GO (0) or NO (40, every reason); a read that fails is its own exit
/// code (21 or the controller's), never a GO. Never writes. STUB (S7 WP3 red).
public sealed interface GateCommand {
    static Cli.Answer run(long pr, String sha, String base, GitHub github, Accepts accepts) {
        return Cli.Answer.answer(1, "", "not implemented\n");
    }

    record unused() implements GateCommand {}
}

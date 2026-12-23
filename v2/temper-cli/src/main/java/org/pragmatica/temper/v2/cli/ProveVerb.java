package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Set;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.prove.ProofSources;
import org.pragmatica.temper.v2.cli.prove.ProofText;
import org.pragmatica.temper.v2.cli.prove.Proving;


/// `temper prove <dir> --plan [--base REF] [--head REF]` (temper#553): prints what proving the commit takes and sends nothing, so it
/// needs no controller and no key. Exit 0 when there are tests to run, 20 when none is selected, 2 for every refusal.
public sealed interface ProveVerb {
    int REFUSED = 2;
    int NO_TEST = 20;
    String BASE = "origin/HEAD";
    String SYNOPSIS = "usage: temper prove <dir> --plan [--base REF] [--head REF]";

    static Cli.Answer run(List<String> args, ProofSources proofs) {
        return Flags.parse(args,
                           Set.of("--base", "--head"),
                           Set.of("--plan"))
                    .flatMap(flags -> planned(flags, proofs))
                    .fold(ProveVerb::refused, answer -> answer);
    }

    private static Result<Cli.Answer> planned(Flags flags, ProofSources proofs) {
        if (flags.positional().size() != 1) {
            return Refusal.usage(SYNOPSIS).result();
        }

        if (!flags.has("--plan")) {
            return Refusal.usage("prove: sending the jobs is not available yet; --plan prints them").result();
        }

        var directory = flags.positional().getFirst();
        var base = flags.value("--base").or(BASE);

        return proofs.read(directory,
                           base,
                           flags.value("--head").or("HEAD"))
                     .map(proving -> answer(proving, directory, base));
    }

    private static Cli.Answer answer(Proving proving, String directory, String base) {
        var text = ProofText.proofText(proving, directory, base);

        return ProofText.noTest(proving)
                        .map(why -> Cli.Answer.answer(NO_TEST, text + "no test is selected: " + why + "\n", ""))
                        .or(() -> Cli.Answer.answer(0, text, ""));
    }

    private static Cli.Answer refused(Cause cause) {
        return Cli.Answer.answer(REFUSED, "", cause.message() + "\n");
    }

    record unused() implements ProveVerb {}
}

package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.stream.Stream;


/// `builder add <name>` prints the one command that makes a fresh server the builder of that name, and `builder open <name> <a build with --wait>` runs that
/// build on it and, only when it passed, lets the builder have jobs. Both need the admin key.
/// MARKED GUESSES: the setup comes from the latest release, not from the release the controller runs, which it does not tell; what a builder is checked with is the caller's choice,
/// because a list of check jobs here would have to be changed with the repositories.
public sealed interface BuilderVerb {
    String CAUSE = "ours";
    String RELEASE = "https://github.com/pragmaticalabs/temper/releases/latest/download/setup-builder";

    String USAGE = "builder needs: add <name> | open <name> --wait <min> <the other flags of a build> -- <maven arguments>";

    static Cli.Answer run(List<String> args, Env env) {
        if (args.size() < 2) {
            return usage();
        }

        var rest = args.subList(2, args.size());

        return switch (args.getFirst()) {
            case "add" -> rest.isEmpty()
                          ? add(args.get(1), env.builders())
                          : usage();
            case "open" -> open(args.get(1), rest, env);
            default -> usage();
        };
    }

    /// The address is looked at before the code is asked for: a code nobody can use would still replace the one before it.
    private static Cli.Answer add(String name, Builders builders) {
        return builders.address()
                       .flatMap(address -> builders.enrolCode(name, CAUSE)
                                                   .map(code -> command(address, code)))
                       .fold(Cli::failed, BuilderVerb::said);
    }

    private static String command(String address, String code) {
        return "curl -fsSLo setup-builder " + RELEASE + " && sudo python3 setup-builder " + address + " " + code + "\n";
    }

    private static Cli.Answer said(String command) {
        return Cli.Answer.answer(0,
                                 command,
                                 "Run this on the new server (Ubuntu 24.04) within an hour; the code works once.\n");
    }

    /// The build is pinned to the builder and run afresh, so that a pass of another builder does not count for this one.
    private static Cli.Answer open(String name, List<String> build, Env env) {
        if (!build.contains("--wait")) {
            return usage();
        }

        var checked = SubmitVerbs.build(Stream.concat(Stream.of("--host", name, "--fresh"), build.stream()).toList(),
                                        env);

        return checked.code() == 0
               ? env.builders()
                    .undrain(name, CAUSE)
                    .fold(Cli::failed,
                          _ -> Cli.Answer.answer(0,
                                                 checked.out() + name + " passed its check and takes jobs now\n",
                                                 checked.err()))
               : Cli.Answer.answer(checked.code(),
                                   checked.out(),
                                   checked.err() + name + " stays as it was: its check did not pass\n");
    }

    private static Cli.Answer usage() {
        return Cli.failed(Refusal.usage(USAGE));
    }

    record unused() implements BuilderVerb {}
}

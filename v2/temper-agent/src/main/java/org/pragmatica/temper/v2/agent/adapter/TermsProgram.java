package org.pragmatica.temper.v2.agent.adapter;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.guard.GuardTerms;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// The terms the agent decides by, read through `temper-terms`, the one program that turns the terms file into numbers (design
/// 5.1; a second parser here is a second authority): `get A | arc_cap | reserve | disk_floor`, each one integer and a newline, and
/// the sha-256 of the terms file, which the poll reports as `terms_sha256`. Read at every use (MARKED GUESS G1: five short
/// processes per poll, in exchange for a terms file that is never stale); a refusal, an output that is not one integer, a program
/// that cannot be started or an absent file is a failure, never a default. `overlap` is `none` until C17 reads it (the upper
/// bound, `GuardTerms`). The runner sets no deadline (`HostAdapters.processRunner`): the bounded runner of S2 WP8 replaces it once
/// that merges.
public record TermsProgram(CommandRunner runner, HostFiles files, String workspace) implements TermsSource {
    private static final String PROGRAM = "temper-terms";
    private static final String TERMS_FILE = "/etc/temper/terms";
    private static final Pattern ONE_INTEGER = Pattern.compile("[0-9]+\n");

    public TermsProgram(CommandRunner runner, HostFiles files, String workspace) {
        this.runner = runner;
        this.files = files;
        this.workspace = workspace;
        Components.nonNull(this);
    }

    public static TermsProgram termsProgram(CommandRunner runner, HostFiles files, String workspace) {
        return new TermsProgram(runner, files, workspace);
    }

    @Override
    public Result<AgentTerms> read() {
        return Result.all(term("A"),
                          term("arc_cap"),
                          term("reserve"),
                          term("disk_floor"),
                          sha256())
                     .flatMap(this::terms);
    }

    private Result<AgentTerms> terms(long a, long arcCap, long reserve, long diskFloor, String sha256) {
        return GuardTerms.guardTerms(arcCap,
                                     reserve,
                                     Option.none(),
                                     diskFloor,
                                     workspace)
                         .map(guard -> AgentTerms.agentTerms(a, guard, sha256));
    }

    private Result<Long> term(String name) {
        var argv = List.of(PROGRAM, "get", name);

        return runner.run(argv)
                     .flatMap(output -> output.stdout(argv))
                     .flatMap(text -> integer(name, text));
    }

    private static Result<Long> integer(String name, String text) {
        return ONE_INTEGER.matcher(text).matches()
               ? Result.lift(Causes::fromThrowable,
                             () -> Long.parseLong(text.strip()))
               : Causes.cause("temper-terms get " + name + " did not print exactly one integer").result();
    }

    private Result<String> sha256() {
        return files.read(TERMS_FILE)
                    .flatMap(text -> Result.lift(Causes::fromThrowable,
                                                 () -> HexFormat.of()
                                                                .formatHex(MessageDigest.getInstance("SHA-256")
                                                                                        .digest(text.getBytes(StandardCharsets.UTF_8)))));
    }
}

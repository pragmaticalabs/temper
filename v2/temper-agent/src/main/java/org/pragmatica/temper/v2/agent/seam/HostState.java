package org.pragmatica.temper.v2.agent.seam;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;


/// The files the agent and its operators own, not the kernel's: the ticket directories under the state directory and the terms file.
/// Their text is JSON or an operator's file, never a `/proc` or `/sys` table, so it has no `Grammar`; it still enters the agent
/// through the seam only (`HostFiles` is asked for text nowhere outside this package, `HostReadGateTest`), and the one reader of a
/// figure a command prints (`integer`) and of a file's digest (`sha256`) is here too (MARKED GUESS G6: a seam door for state files
/// rather than a grammar per file; the gate's pattern fits it, the design rows do not say).
public sealed interface HostState {
    /// The file's text and proof of its absence, as `HostFiles.find`: `none` when the host answers no such file.
    static Result<Option<String>> find(HostFiles files, String path) {
        return files.find(path);
    }

    /// The file's text; a file that is not there is a failure.
    static Result<String> read(HostFiles files, String path) {
        return files.read(path);
    }

    /// The sha-256 of the file's bytes, lower-case hex.
    static Result<String> sha256(HostFiles files, String path) {
        return files.read(path)
                    .flatMap(HostState::digest);
    }

    /// One integer and one line end, nothing else (`12\n`): a refusal text, two lines, a sign, a trailing letter, an empty line or a
    /// text that is not ended by its line end is a failure, never a default.
    static Result<Long> integer(String what, String text) {
        return text.equals(text.strip() + "\n")
               ? HostText.number(what, text)
               : Causes.cause(what + " did not print exactly one integer").result();
    }

    private static Result<String> digest(String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))));
    }

    record unused() implements HostState {}
}

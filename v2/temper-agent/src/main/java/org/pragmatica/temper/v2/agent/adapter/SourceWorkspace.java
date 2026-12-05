package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;


/// The workspace of one job from its source bundle (D:1126-1129, TK3), made or refused before anything of the job runs. The
/// invariant: the workspace holds exactly the tree of the submitted `HEAD`, or the ticket is refused with a named `SourceError`.
/// The order is the enforcer, each step cheaper than the next and none of them touching the mirror before the bundle is proven:
/// fetch; size (64 MiB, before the hash or git runs); sha256 against the name the offer gave; the bundle's `HEAD` against the sha
/// the submit named; `git bundle verify` against the mirror (a base the host lacks is `BaseMissing`, a damaged bundle is
/// `Unverifiable`); only then the bundle's commits enter the mirror (`git fetch`, pinned under `refs/srcb/<head>`), the worktree is
/// added detached at the head, and the tree is read back: `HEAD` is the submitted sha and `git status --porcelain` is empty.
/// The bundle is written to a file in the mirror directory for the steps that need a file and removed afterwards; a removal that
/// fails fails the preparation (the conservative direction: no silent leftover), after the real outcome has been decided.
/// All git calls go through the `CommandRunner` seam, as an argument vector.
public record SourceWorkspace(SourceFetch fetch, CommandRunner git, Path mirror) {
    public static SourceWorkspace sourceWorkspace(SourceFetch fetch, CommandRunner git, Path mirror) {
        return new SourceWorkspace(fetch, git, mirror);
    }

    /// The workspace at `workspace` for the bundle named `bundleSha256` and the commit `headSha`; the path of the workspace.
    public Result<Path> prepare(String bundleSha256, String headSha, Path workspace) {
        return fetch.fetch(bundleSha256)
                    .flatMap(SourceWorkspace::withinCap)
                    .flatMap(content -> named(content, bundleSha256))
                    .flatMap(content -> stored(content).flatMap(file -> cleaned(file,
                                                                                imported(file, headSha))))
                    .flatMap(_ -> made(headSha, workspace));
    }

    private static Result<byte[]> withinCap(byte[] content) {
        return content.length > SourceError.TooLarge.LIMIT
               ? SourceError.TooLarge.tooLarge(content.length).result()
               : Result.success(content);
    }

    private static Result<byte[]> named(byte[] content, String expected) {
        return Result.lift(failed("hash"),
                           (ThrowingFn0<String>)() -> HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)))
                     .flatMap(found -> found.equals(expected)
                                       ? Result.success(content)
                                       : SourceError.HashMismatch.hashMismatch(expected, found).<byte[]> result());
    }

    private Result<Path> stored(byte[] content) {
        return Result.lift(failed("store the bundle"),
                           (ThrowingFn0<Path>)() -> Files.write(Files.createTempFile(mirror, "bundle-", ".bundle"),
                                                                content));
    }

    /// The bundle file is removed whatever the outcome was (the removal is attempted before `outcome` is looked at); the outcome's own
    /// failure is the one reported when both fail.
    private static Result<Unit> cleaned(Path file, Result<Unit> outcome) {
        return reported(outcome,
                        Result.lift(failed("remove the bundle"), (ThrowingFn0<Boolean>)() -> Files.deleteIfExists(file)));
    }

    private static Result<Unit> reported(Result<Unit> outcome, Result<Boolean> removal) {
        return outcome.flatMap(done -> removal.map(_ -> done));
    }

    private Result<Unit> imported(Path file, String headSha) {
        return bundleHead(file).flatMap(found -> found.equals(headSha)
                                                 ? Result.success(Unit.unit())
                                                 : SourceError.HeadMismatch.headMismatch(headSha, found).<Unit> result())
                         .flatMap(_ -> verified(file))
                         .flatMap(_ -> entered(file, headSha));
    }

    /// The commit the bundle's `HEAD` ref names, from `git bundle list-heads` (a header read: it needs no mirror and no pack). Asked
    /// for the one ref, git answers a line `<sha> HEAD`; no line means the bundle has no `HEAD`.
    private Result<String> bundleHead(Path file) {
        return run(mirror,
                   SourceWorkspace::unverifiable,
                   "bundle",
                   "list-heads",
                   file.toString(),
                   "HEAD").map(String::strip)
                  .flatMap(SourceWorkspace::headOf);
    }

    private static Result<String> headOf(String line) {
        return line.isEmpty()
               ? SourceError.Unverifiable.unverifiable("the bundle has no HEAD ref").<String> result()
               : Result.success(line.replace(" HEAD", ""));
    }

    private Result<Unit> verified(Path file) {
        return run(mirror, SourceWorkspace::verifyRefusal, "bundle", "verify", file.toString()).map(_ -> Unit.unit());
    }

    private Result<Unit> entered(Path file, String headSha) {
        return run(mirror,
                   detail -> SourceError.NotMade.notMade("unbundle", detail),
                   "fetch",
                   "--quiet",
                   "--no-tags",
                   file.toString(),
                   "HEAD:refs/srcb/" + headSha).map(_ -> Unit.unit());
    }

    private Result<Path> made(String headSha, Path workspace) {
        return parentOf(workspace).flatMap(_ -> run(mirror,
                                                    detail -> SourceError.NotMade.notMade("worktree", detail),
                                                    "worktree",
                                                    "add",
                                                    "--detach",
                                                    workspace.toString(),
                                                    headSha))
                       .flatMap(_ -> read(headSha, workspace))
                       .map(_ -> workspace);
    }

    private static Result<Path> parentOf(Path workspace) {
        return Result.lift(failed("create the workspace directory"),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(workspace.toAbsolutePath().getParent()));
    }

    /// The tree read back: `HEAD` is the submitted sha (VR6) and nothing is modified or untracked.
    private Result<Unit> read(String headSha, Path workspace) {
        return run(workspace, SourceWorkspace::wrong, "rev-parse", "HEAD").flatMap(found -> found.strip()
                                                                                                 .equals(headSha)
                                                                                            ? Result.success(Unit.unit())
                                                                                            : SourceError.WorkspaceWrong.workspaceWrong("HEAD is " + found.strip()
                                                                                                                                       + ", not " + headSha).<Unit> result())
                  .flatMap(_ -> run(workspace, SourceWorkspace::wrong, "status", "--porcelain"))
                  .flatMap(status -> status.isBlank()
                                     ? Result.success(Unit.unit())
                                     : SourceError.WorkspaceWrong.workspaceWrong("the tree is not clean: " + status.strip()).<Unit> result());
    }

    /// One git call in `directory`: the output of a command that exited 0, or the cause `refusal` makes of the text of one that did not.
    private Result<String> run(Path directory, Fn1<Cause, String> refusal, String... arguments) {
        return git.run(command(directory, arguments))
                  .flatMap(output -> succeeded(output, refusal));
    }

    private static List<String> command(Path directory, String... arguments) {
        var argv = new ArrayList<String>(List.of("git", "-C", directory.toString()));

        argv.addAll(List.of(arguments));

        return argv;
    }

    private static Result<String> succeeded(CommandOutput output, Fn1<Cause, String> refusal) {
        return output.exit() == 0
               ? Result.success(output.output())
               : refusal.apply(output.output().strip())
                        .result();
    }

    private static Cause unverifiable(String detail) {
        return SourceError.Unverifiable.unverifiable(detail);
    }

    private static Cause verifyRefusal(String detail) {
        return detail.contains("prerequisite")
               ? SourceError.BaseMissing.baseMissing(detail)
               : SourceError.Unverifiable.unverifiable(detail);
    }

    private static Cause wrong(String detail) {
        return SourceError.WorkspaceWrong.workspaceWrong(detail);
    }

    private static Fn1<Cause, Throwable> failed(String step) {
        return thrown -> SourceError.NotMade.notMade(step,
                                                     Causes.fromThrowable(thrown).message());
    }
}

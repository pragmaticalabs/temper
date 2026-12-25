package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;


/// The workspace of one job from its source bundle (D:1126-1129, TK3), made or refused before anything of the job runs. The
/// invariant: the workspace holds exactly the tree of the submitted `HEAD`, or the ticket is refused with a named `SourceError`.
/// The order is the enforcer, each step cheaper than the next and none of them touching the mirror before the bundle is proven:
/// the submitted sha is 40 lowercase hex (before anything is fetched or any git argument vector is built); fetch; size (64 MiB,
/// before the hash or git runs); sha256 against the name the offer gave; the bundle's `HEAD` against the sha the submit named;
/// `git bundle verify` against the mirror (a base the host lacks is `BaseMissing`, a damaged bundle is `Unverifiable`); only then the
/// bundle's commits enter the mirror (`git fetch`, pinned under `refs/srcb/<head>`), the worktree is added detached at the head,
/// and the tree is read back: `HEAD` is the submitted sha and `git status --porcelain` is empty. Every failure from the add on
/// (a failed add included) removes the worktree before the refusal returns, so a retry at the same id starts clean.
/// The bundle is written to a file in the mirror directory for the steps that need a file and removed afterwards; a removal that
/// fails fails the preparation (the conservative direction: no silent leftover), after the real outcome has been decided.
/// All git calls go through the `CommandRunner` seam, as an argument vector built by [GitCommand] and run under its one pinned environment, and the
/// text git answers is read only by the grammar parser. The production runner is the bounded one: every git call has a deadline.
public record SourceWorkspace(SourceFetch fetch,
                              CommandRunner git,
                              Path mirror,
                              MirrorCare care,
                              String repo,
                              Option<Path> ticket) {
    /// The deadline of one git call of the production runner (MARKED GUESS: a fetch of a 64 MiB bundle and a checkout finish well inside it).
    public static final Duration GIT_DEADLINE = Duration.ofMinutes(5);
    private static final String SHA = "[0-9a-f]{40}";
    private static final String FETCH = "fetch";
    private static final String NO_CLEANUP = "--no-auto-gc";

    /// The workspace maker whose git is the agent's bounded runner (`HostAdapters.boundedRunner`).
    public static SourceWorkspace sourceWorkspace(SourceFetch fetch, Path mirror) {
        return sourceWorkspace(fetch,
                               HostAdapters.boundedRunner(GIT_DEADLINE),
                               mirror,
                               MirrorCare.untouched(),
                               mirror.toString());
    }

    /// One preparation's view of a mirror: `care` holds the exclusion of `mirror` and clears it after a kill, `repo` names it in the alarm.
    public static SourceWorkspace sourceWorkspace(SourceFetch fetch,
                                                  CommandRunner git,
                                                  Path mirror,
                                                  MirrorCare care,
                                                  String repo) {
        return new SourceWorkspace(fetch, git, mirror, care, repo, Option.none());
    }

    /// The workspace at `workspace` for the bundle named `bundleSha256` and the commit `headSha`; the path of the workspace.
    public Result<Path> prepare(String bundleSha256, String headSha, Path workspace) {
        return forTicket(workspace).bundled(bundleSha256, headSha, workspace);
    }

    private SourceWorkspace forTicket(Path workspace) {
        return new SourceWorkspace(fetch,
                                   git,
                                   mirror,
                                   care,
                                   repo,
                                   Option.some(workspace.toAbsolutePath()));
    }

    private Result<Path> bundled(String bundleSha256, String headSha, Path workspace) {
        return submitted(headSha).flatMap(_ -> fetch.fetch(bundleSha256))
                        .flatMap(SourceWorkspace::withinCap)
                        .flatMap(content -> named(content, bundleSha256))
                        .flatMap(content -> readable().map(_ -> content))
                        .flatMap(content -> stored(content).flatMap(file -> cleaned(file,
                                                                                    imported(file, headSha))))
                        .flatMap(_ -> proven(headSha))
                        .flatMap(_ -> made(headSha,
                                           workspace.toAbsolutePath()));
    }

    /// The workspace at `workspace` for the commit `headSha` when the accept names no bundle (a sha source, C-S4H-WIRING item 4): the commit is in the mirror already, or it is
    /// fetched into it by name (`git fetch origin <sha>:refs/srcb/<sha>`, pinned like a bundle's head), and the worktree is added and read back as for a bundle. The ONE
    /// `SourceError` table applies: a sha that is not 40 lowercase hex is `BadHead` (terminal); a fetch that fails, whether it could not run or git refused it, is `NotMade`
    /// (transient: the host's network or GitHub's answer says nothing about the source), so the ticket is run again.
    public Result<Path> fromSha(String headSha, Path workspace) {
        return forTicket(workspace).fetched(headSha, workspace);
    }

    private Result<Path> fetched(String headSha, Path workspace) {
        return submitted(headSha).flatMap(sha -> readable().map(_ -> sha))
                        .flatMap(this::held)
                        .flatMap(_ -> proven(headSha))
                        .flatMap(_ -> made(headSha,
                                           workspace.toAbsolutePath()));
    }

    /// #550: whether the commit `headSha` holds a regular file at `file`, asked of git in the made workspace; anything else there is `ScriptFile.Unusable`, which names it (terminal, `PrepareExits`). A listing git could not print says nothing about
    /// the commit, whose tree the workspace was just made from, so it is `NotMade` (transient). The listing is read by `ScriptFile`, not by the grammar parser: the CLI reads the same text by the same rule at submit.
    public Result<Unit> holdsScript(String headSha, String file, Path workspace) {
        return run(workspace,
                   detail -> SourceError.NotMade.notMade("script", detail),
                   ScriptFile.listingCommand(headSha, file).toArray(String[]::new)).flatMap(printed -> ScriptFile.listing(file,
                                                                                                                          printed))
                  .map(_ -> Unit.unit());
    }

    /// FER (degrade forward): a commit the mirror lacks is asked of `origin` by name; the guarantee is that a commit absent from the mirror is either fetched or the
    /// ticket ends transient, never a workspace at some other commit; the mechanism is that the worktree add and the read-back that follow name the sha itself.
    private Result<Unit> held(String headSha) {
        return contains(headSha).flatMap(present -> present
                                                    ? Result.success(Unit.unit())
                                                    : named(headSha));
    }

    /// Whether the mirror holds the commit: git's own answer (`cat-file -e` exits 0 or not); a command that could not RUN is `NotMade`.
    private Result<Boolean> contains(String headSha) {
        return ran(mirror, "cat-file", "-e", headSha + "^{commit}").map(output -> output.exit() == 0);
    }

    private Result<Unit> named(String headSha) {
        return run(mirror,
                   detail -> SourceError.NotMade.notMade("fetch of " + headSha, detail),
                   "fetch",
                   "--quiet",
                   "--no-tags",
                   "origin",
                   headSha + ":refs/srcb/" + headSha).map(_ -> Unit.unit());
    }

    /// Clears what an earlier preparation at `workspace` left (a stop between the add and the write of `accept.json`): the book is the authority, a
    /// workspace of an id the book does not hold is garbage. A failure to clear is not reported here: the preparation that follows fails at its own add
    /// (`NotMade`), never as a silent success.
    public Result<Unit> discarded(Path workspace) {
        return forTicket(workspace).removed(workspace.toAbsolutePath())
                        .fold(_ -> Result.success(Unit.unit()),
                              _ -> Result.success(Unit.unit()));
    }

    private static Result<String> submitted(String headSha) {
        return Verify.ensure(headSha, Verify.Is::matches, SHA, sha -> SourceError.BadHead.badHead(sha));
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
                                                                content))
                     .map(this::inUse);
    }

    private Path inUse(Path file) {
        care.inUse(mirror, file);

        return file;
    }

    /// The bundle file is removed whatever the outcome was (the removal is attempted before `outcome` is looked at); the outcome's own
    /// failure is the one reported when both fail.
    private Result<Unit> cleaned(Path file, Result<Unit> outcome) {
        care.released(mirror);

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
    /// for the one ref, git answers the one record `<sha> HEAD`; the grammar reads it, and no record means the bundle has no `HEAD`.
    private Result<String> bundleHead(Path file) {
        return run(mirror, SourceWorkspace::unverifiable, "bundle", "list-heads", file.toString(), "HEAD").flatMap(text -> word(Grammar.BUNDLE_HEAD,
                                                                                                                                "head",
                                                                                                                                text,
                                                                                                                                SourceWorkspace::unverifiable));
    }

    /// A base the mirror lacks may be a commit it has not fetched yet: the mirror is brought up to date ONCE and the bundle verified once more. A base still
    /// missing may be on no branch of `origin` any more (the branch of a merge queue is deleted, temper#610): it is asked of `origin` ONCE by its id, and a third
    /// miss is the refusal (the whole preparation is bounded by its deadline, so this is never a loop). Any other refusal is final.
    private Result<Unit> verified(Path file) {
        return retried(retried(verification(file), file, _ -> updated()), file, this::basesFetched);
    }

    private Result<Unit> retried(Result<Unit> tried,
                                 Path file,
                                 Fn1<Result<Boolean>, SourceError.BaseMissing> fetching) {
        return tried.fold(cause -> refetched(cause, file, fetching), done -> Result.success(done));
    }

    private Result<Unit> verification(Path file) {
        return run(mirror, SourceWorkspace::verifyRefusal, "bundle", "verify", file.toString()).map(_ -> Unit.unit());
    }

    /// FER (degrade forward): a fetch that fails (no `origin`, no network) leaves the base as missing as it was, so the refusal is the `BaseMissing` the first
    /// verification gave, named, and not the fetch's own failure: the guarantee is that a base the host cannot supply is one refusal whatever the reason, the
    /// mechanism is that the fetch's failure is dropped for the first verification's cause. `SourceWorkspaceTest` pins it with a mirror that has no remote.
    private Result<Unit> refetched(Cause cause, Path file, Fn1<Result<Boolean>, SourceError.BaseMissing> fetching) {
        return cause instanceof SourceError.BaseMissing missing
               ? fetching.apply(missing)
                         .flatMap(updated -> updated
                                             ? verification(file)
                                             : cause.<Unit> result())
               : cause.<Unit> result();
    }

    /// The mirror is a `git clone --mirror`, so `origin` names where it came from (MARKED GUESS: the host's provisioning, the REQUIRED row `SourceMirror.provisioned`).
    /// Whether origin was fetched, by git's own answer: a fetch that gave none (killed, never in its scope) is the failure itself, never
    /// a missing base.
    private Result<Boolean> updated() {
        return accepted("fetch", "--quiet", "--no-tags", "origin");
    }

    /// The commits the refusal names, fetched by id and pinned like a bundle's head; false when `origin` does not serve one of them.
    private Result<Boolean> basesFetched(SourceError.BaseMissing missing) {
        return HostText.table(Grammar.PREREQUISITES_MISSING,
                              missing.detail())
                       .flatMap(HostTable::list)
                       .flatMap(this::fetchedById);
    }

    private Result<Boolean> fetchedById(List<String> bases) {
        return bases.isEmpty()
               ? Result.success(false)
               : acceptedOn(bases.stream().map(base -> base + ":refs/srcb/" + base),
                            "fetch",
                            "--quiet",
                            "--no-tags",
                            "origin");
    }

    /// Whether git answered zero; a call that ended without git's own answer is a failure.
    private Result<Boolean> accepted(String... arguments) {
        return ran(mirror, arguments).map(output -> output.exit() == 0);
    }

    private Result<Boolean> acceptedOn(Stream<String> refs, String... arguments) {
        return accepted(Stream.concat(Stream.of(arguments), refs).toArray(String[]::new));
    }

    /// A clearing still owed is made here, before the preparation stores its bundle in the mirror: made later, it would take that bundle for
    /// a left one. A mirror that was cleared and not proven since then reads its refs before it is used.
    private Result<Unit> readable() {
        return care.settled(mirror, ticket)
                   .flatMap(_ -> care.unproven(mirror)
                                 ? repaired(this::refsSound)
                                 : Result.success(Unit.unit()));
    }

    /// The proof of a cleared mirror for the commit needed, once it is there: refs, the commit and its tree.
    private Result<Unit> proven(String headSha) {
        return care.unproven(mirror)
               ? repaired(() -> commitSound(headSha)).map(_ -> care.proved(mirror, repo))
               : Result.success(Unit.unit());
    }

    private Result<Boolean> refsSound() {
        return accepted("for-each-ref");
    }

    private Result<Boolean> commitSound(String headSha) {
        return refsSound().flatMap(sound -> sound
                                            ? accepted("cat-file", "-e", headSha + "^{commit}")
                                            : Result.success(false))
                        .flatMap(sound -> sound
                                          ? accepted("cat-file", "-e", headSha + "^{tree}")
                                          : Result.success(false));
    }

    /// The proof; if it fails, one refetch of everything (a plain fetch would not bring back an object the refs claim is there) and the
    /// proof again; still failing, the host's mirror is damaged: alarm, and the ticket is booked again. The mirror is never removed.
    private Result<Unit> repaired(Supplier<Result<Boolean>> proof) {
        return proof.get()
                    .flatMap(sound -> sound
                                      ? Result.success(Unit.unit())
                                      : refetchedAll(proof));
    }

    private Result<Unit> refetchedAll(Supplier<Result<Boolean>> proof) {
        return accepted("fetch", "--quiet", "--no-tags", "--refetch", "origin").flatMap(_ -> proof.get())
                       .flatMap(sound -> sound
                                         ? Result.success(Unit.unit())
                                         : damaged());
    }

    private Result<Unit> damaged() {
        care.damaged(repo);

        return SourceError.NotMade.notMade("mirror proof",
                                           "the mirror of " + repo + " is damaged and could not be repaired").result();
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
        return parentOf(workspace).flatMap(_ -> populated(headSha, workspace))
                       .map(_ -> workspace);
    }

    /// The add and the read-back, and the worktree gone again when either failed.
    private Result<Unit> populated(String headSha, Path workspace) {
        return removedOnFailure(workspace, added(headSha, workspace).flatMap(_ -> read(headSha, workspace)));
    }

    private Result<Unit> added(String headSha, Path workspace) {
        return run(mirror,
                   detail -> SourceError.NotMade.notMade("worktree", detail),
                   "worktree",
                   "add",
                   "--detach",
                   workspace.toString(),
                   headSha).map(_ -> Unit.unit());
    }

    /// BER (compensate by inverse): `worktree remove` and `prune` are the inverse of `worktree add`, run when the add or the read-back
    /// failed, and the refusal that is returned is the failure that caused them, named as it was. The guarantee it earns is that a
    /// retry at the same id finds neither a directory nor a registered worktree; when the inverse fails too, the guarantee is lost for
    /// that id and the retry fails at its own add (`NotMade`), never as a silent success. `SourceWorkspaceTest` pins both.
    private Result<Unit> removedOnFailure(Path workspace, Result<Unit> outcome) {
        return outcome.fold(cause -> afterRemoval(workspace, cause), _ -> outcome);
    }

    private Result<Unit> afterRemoval(Path workspace, Cause cause) {
        return removed(workspace).fold(_ -> cause.<Unit> result(), _ -> cause.<Unit> result());
    }

    private Result<Unit> removed(Path workspace) {
        return Result.all(unregistered(workspace),
                          run(mirror,
                              detail -> SourceError.NotMade.notMade("worktree prune", detail),
                              "worktree",
                              "prune"))
                     .map((_, _) -> Unit.unit());
    }

    /// A killed `worktree add` leaves its entry locked: forced twice it goes, unless the workspace's `.git` was not written yet; then
    /// it is unlocked and the directory deleted, and the prune that follows drops the entry.
    private Result<Unit> unregistered(Path workspace) {
        return run(mirror,
                   detail -> SourceError.NotMade.notMade("worktree remove", detail),
                   "worktree",
                   "remove",
                   "--force",
                   "--force",
                   workspace.toString()).fold(refusal -> unlocked(workspace, refusal),
                                              _ -> Result.success(Unit.unit()));
    }

    private Result<Unit> unlocked(Path workspace, Cause refusal) {
        return accepted("worktree", "unlock", workspace.toString()).flatMap(wasLocked -> wasLocked
                                                                                         ? MirrorCare.deleted(workspace)
                                                                                         : refusal.<Unit> result());
    }

    private static Result<Path> parentOf(Path workspace) {
        return Result.lift(failed("create the workspace directory"),
                           (ThrowingFn0<Path>)() -> Files.createDirectories(workspace.getParent()));
    }

    /// The tree read back: `HEAD` is the submitted sha (VR6) and nothing is modified or untracked.
    private Result<Unit> read(String headSha, Path workspace) {
        return checkedOut(workspace).flatMap(found -> found.equals(headSha)
                                                      ? Result.success(Unit.unit())
                                                      : SourceError.WorkspaceWrong.workspaceWrong("HEAD is " + found
                                                                                                 + ", not " + headSha).<Unit> result())
                         .flatMap(_ -> clean(workspace));
    }

    private Result<String> checkedOut(Path workspace) {
        return run(workspace, SourceWorkspace::wrong, "rev-parse", "HEAD").flatMap(text -> word(Grammar.COMMIT_ID,
                                                                                                "sha",
                                                                                                text,
                                                                                                SourceWorkspace::wrong));
    }

    private Result<Unit> clean(Path workspace) {
        return run(workspace, SourceWorkspace::wrong, "status", "--porcelain").flatMap(SourceWorkspace::untouched);
    }

    /// A tree with nothing changed or untracked is the text with no line; a line is a path that is not the submitted tree.
    private static Result<Unit> untouched(String text) {
        return HostText.table(Grammar.CLEAN_TREE, text)
                       .<Unit> map(_ -> Unit.unit())
                       .mapError(cause -> wrong("the tree is not clean: " + cause.message()));
    }

    /// The one named word of the text git answered, by the grammar's form; a text that does not fit it is the cause `refusal` makes of
    /// what the parser said.
    private static Result<String> word(Grammar grammar, String name, String text, Fn1<Cause, String> refusal) {
        return HostText.table(grammar, text)
                       .flatMap(table -> table.word(name))
                       .mapError(cause -> refusal.apply(cause.message()));
    }

    /// One git call in `directory`: the output of a command that exited 0, or the cause `refusal` makes of the text of one that did not. A command that could not RUN to an answer
    /// (its deadline, an IO error: the runner's failure channel) says nothing about the source, so it is `NotMade`, transient (C-V241-R1 item 2); only git's own answer is refused.
    private Result<String> run(Path directory, Fn1<Cause, String> refusal, String... arguments) {
        return ran(directory, arguments).flatMap(output -> succeeded(output, refusal));
    }

    /// The ONE `git.run` call site of the workspace (`GitRunnerRuleTest`): the argument vector and the pinned environment of `GitCommand`; a command that could not RUN is `NotMade`.
    /// The one git call: under the mirror's exclusion, after a clearing a kill left owing, and followed by the clearing when it ends
    /// without git's own answer (signal, memory, deadline, never in its scope).
    private Result<CommandOutput> ran(Path directory, String... arguments) {
        return care.excluded(mirror,
                             () -> care.settled(mirror, ticket)
                                       .flatMap(_ -> called(directory, arguments)));
    }

    private Result<CommandOutput> called(Path directory, String... arguments) {
        return git.run(GitCommand.gitCommand(directory, arguments),
                       GitCommand.ENVIRONMENT)
                  .fold(cause -> unanswered(cause, directory, arguments),
                        output -> answered(output, arguments));
    }

    /// A fetch with its cleanup that git ended itself with 0 shows that the mirror's cleanup fits its memory.
    private Result<CommandOutput> answered(CommandOutput output, String... arguments) {
        if (output.exit() == 0 && cleansUp(arguments)) {
            care.fetched(repo);
        }

        return Result.success(output);
    }

    private static boolean cleansUp(String... arguments) {
        return FETCH.equals(arguments[0]) && Stream.of(arguments).noneMatch(NO_CLEANUP::equals);
    }

    /// FER (degrade forward, temper#589): a fetch killed for its memory is repeated ONCE without the cleanup it starts, after the clearing. The cleanup stays due, so without
    /// this every later preparation of the host would end the same way; the alarm names the mirror. A clearing that was refused allows no further git.
    private Result<CommandOutput> unanswered(Cause cause, Path directory, String... arguments) {
        var notMade = SourceError.NotMade.notMade("git " + arguments[0], cause.message());

        return care.cleared(mirror, ticket)
                   .fold(Cause::<CommandOutput> result,
                         _ -> cause instanceof ScopedGit.OutOfMemory && cleansUp(arguments)
                              ? withoutCleanup(cause, directory, arguments)
                              : notMade.<CommandOutput> result());
    }

    private Result<CommandOutput> withoutCleanup(Cause cause, Path directory, String... arguments) {
        care.outgrown(repo, cause);

        return called(directory,
                      Stream.concat(Stream.of(arguments[0], NO_CLEANUP),
                                    Stream.of(arguments).skip(1))
                            .toArray(String[]::new));
    }

    private static Result<String> succeeded(CommandOutput output, Fn1<Cause, String> refusal) {
        return output.exit() == 0
               ? Result.success(output.output())
               : refusal.apply(output.output())
                        .result();
    }

    private static Cause unverifiable(String detail) {
        return SourceError.Unverifiable.unverifiable(detail);
    }

    /// A base the repository lacks is the refusal that opens with git's prerequisite line; every other refusal is a damaged bundle.
    private static Cause verifyRefusal(String detail) {
        return HostText.table(Grammar.PREREQUISITES_MISSING, detail).fold(_ -> unverifiable(detail),
                                                                          _ -> SourceError.BaseMissing.baseMissing(detail));
    }

    private static Cause wrong(String detail) {
        return SourceError.WorkspaceWrong.workspaceWrong(detail);
    }

    private static Fn1<Cause, Throwable> failed(String step) {
        return thrown -> SourceError.NotMade.notMade(step,
                                                     Causes.fromThrowable(thrown).message());
    }
}

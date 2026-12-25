package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.MirrorCare;
import org.pragmatica.temper.v2.agent.adapter.ScopedGit;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.source.SourceFetch;
import org.pragmatica.temper.v2.agent.adapter.SourceWorkspace;

import static org.assertj.core.api.Assertions.assertThat;

/// The invariant of the source bundle WP (D:1126-1129, TK3), enforced where the job would start: the workspace a job sees holds
/// exactly the tree of the submitted `HEAD`, or the ticket is refused with a named reason before anything of it reaches the mirror
/// or the workspace. Real git throughout: a work repository with a base and two commits, a bare mirror that holds the base, the
/// bundle `git bundle create - <base>..HEAD` makes. The three failure inputs of the brief: a bundle whose HEAD differs from the
/// submitted sha, a bundle of 64 MiB + 1, a base the host lacks.
class SourceWorkspaceTest {
    @TempDir
    Path directory;

    private Path work;
    private Path mirror;
    private String base;
    private String head;
    private byte[] bundle;
    private final List<String> gitCalls = new CopyOnWriteArrayList<>();
    private final List<String> fetched = new CopyOnWriteArrayList<>();

    @BeforeEach
    void repositories() throws Exception {
        work = Files.createDirectories(directory.resolve("work"));
        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "one\n");
        base = commit("base");
        Files.writeString(work.resolve("a.txt"), "two\n");
        commit("second");
        Files.writeString(work.resolve("b.txt"), "three\n");
        head = commit("third");
        bundle = gitBytes(work, "bundle", "create", "-", base + "..HEAD");
        mirror = bareMirrorHolding(base);
    }

    @Test
    void prepare_makesTheWorkspaceOfTheSubmittedHead_cleanAndWithTheSameTree() throws Exception {
        var workspace = directory.resolve("ws/t-1");
        var made = prepare(bundle, sha256(bundle), head, workspace);

        assertThat(made.isSuccess()).as(describe(made)).isTrue();
        assertThat(git(workspace, "rev-parse", "HEAD").strip()).isEqualTo(head);
        assertThat(git(workspace, "rev-parse", "HEAD^{tree}")).isEqualTo(git(work, "rev-parse", "HEAD^{tree}"));
        assertThat(git(workspace, "status", "--porcelain")).isEmpty();
        assertThat(Files.readString(workspace.resolve("b.txt"))).isEqualTo("three\n");
        assertThat(fetched).containsExactly(sha256(bundle));
    }

    @Test
    void aBundleWhoseHeadDiffersFromTheSubmittedSha_isRefusedBeforeAnythingIsUnbundled() throws Exception {
        var workspace = directory.resolve("ws/t-2");
        var refused = prepare(bundle, sha256(bundle), base, workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.HeadMismatch.class);
        assertThat(((SourceError) cause(refused)).reason()).isEqualTo("head-mismatch");
        assertThat(cause(refused).message()).contains(head).contains(base);
        assertThat(Files.exists(workspace)).as("no workspace").isFalse();
        assertThat(has(mirror, head)).as("the bundle's commits never reached the mirror").isFalse();
    }

    @Test
    void aBaseTheHostLacks_isRefusedNamed_withNoWorkspaceAndNothingUnbundled() throws Exception {
        var empty = directory.resolve("empty-mirror");

        git(directory, "init", "-q", "--bare", empty.toString());

        var workspace = directory.resolve("ws/t-3");
        var refused = unguarded(fetching(bundle), counting(), empty).prepare(sha256(bundle), head, workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.BaseMissing.class);
        assertThat(((SourceError) cause(refused)).reason()).isEqualTo("base-missing");
        assertThat(Files.exists(workspace)).isFalse();
        assertThat(has(empty, head)).isFalse();
    }

    @Test
    void aBaseTheMirrorLacksButItsOriginHas_isFetchedOnce_andTheWorkspaceIsMade() throws Exception {
        var behind = directory.resolve("behind-mirror");

        git(directory, "init", "-q", "--bare", behind.toString());
        git(behind, "remote", "add", "origin", work.toString());
        quiet(behind);
        var workspace = directory.resolve("ws/t-3b");
        var counted = counting();
        var made = unguarded(fetching(bundle), counted, behind).prepare(sha256(bundle), head, workspace);

        assertThat(made.isSuccess()).as(describe(made)).isTrue();
        assertThat(git(workspace, "rev-parse", "HEAD").strip()).isEqualTo(head);
        assertThat(gitCalls.stream().filter(call -> call.contains(" fetch ") && call.endsWith(" origin")).count()).as("the mirror is fetched once").isEqualTo(1);
    }

    /// The base of a merge queue's run after GitHub deleted its branch: no branch of `origin` holds it, and `origin` still serves it by id (temper#610).
    @Test
    void aBaseOnNoBranchOfOrigin_isFetchedByItsId_andTheWorkspaceIsMade() throws Exception {
        var behind = behindAnOriginWithoutBranches(true);
        var workspace = directory.resolve("ws/t-3c");
        var made = unguarded(fetching(bundle), counting(), behind).prepare(sha256(bundle), head, workspace);

        assertThat(made.isSuccess()).as(describe(made)).isTrue();
        assertThat(git(workspace, "rev-parse", "HEAD").strip()).isEqualTo(head);
        assertThat(gitCalls.stream().filter(call -> call.endsWith(" origin " + base + ":refs/srcb/" + base)).count()).as("asked for once by id").isEqualTo(1);
    }

    @Test
    void aBaseThatOriginDoesNotServe_isRefusedNamed_afterOneFetchByItsId() throws Exception {
        var behind = behindAnOriginWithoutBranches(false);
        var refused = unguarded(fetching(bundle), counting(), behind).prepare(sha256(bundle), head, directory.resolve("ws/t-3d"));

        assertThat(cause(refused)).isInstanceOf(SourceError.BaseMissing.class);
        assertThat(cause(refused).message()).contains(base);
        assertThat(gitCalls.stream().filter(call -> call.contains("refs/srcb/")).count()).as("asked for once by id").isEqualTo(1);
    }

    /// A mirror without the base, whose `origin` has no branch; `served` says whether `origin` holds the base's commit all the same.
    private Path behindAnOriginWithoutBranches(boolean served) throws Exception {
        var origin = directory.resolve("origin.git");
        var behind = directory.resolve("behind-queue");

        git(directory, "init", "-q", "--bare", origin.toString());
        git(origin, "config", "uploadpack.allowAnySHA1InWant", "true");
        if (served) {
            git(origin, "fetch", "-q", work.toString(), base);
            Files.deleteIfExists(origin.resolve("FETCH_HEAD"));
        }
        git(directory, "init", "-q", "--bare", behind.toString());
        git(behind, "remote", "add", "origin", origin.toString());
        quiet(behind);
        return behind;
    }

    @Test
    void aBundleOf64MiBPlusOne_isRefusedBeforeGitOrTheHashRuns() {
        var oversized = new byte[(64 << 20) + 1];
        var refused = prepare(oversized, "0".repeat(64), head, directory.resolve("ws/t-4"));

        assertThat(cause(refused)).isInstanceOf(SourceError.TooLarge.class);
        assertThat(((SourceError) cause(refused)).reason()).isEqualTo("bundle-too-large");
        assertThat(gitCalls).as("git never ran").isEmpty();
    }

    @Test
    void aBundleOfExactly64MiB_passesTheSizeGate_andIsRefusedAsNoBundle() {
        var limit = new byte[64 << 20];
        // #293: git 2.43 reads a bundle header one byte per read(2) until a newline; an invalid first line makes it refuse at once instead of after 64 MiB of zeros
        var header = "not a bundle\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

        System.arraycopy(header, 0, limit, 0, header.length);
        var refused = prepare(limit, sha256(limit), head, directory.resolve("ws/t-5"));

        assertThat(cause(refused)).isInstanceOf(SourceError.Unverifiable.class);
        assertThat(((SourceError) cause(refused)).reason()).isEqualTo("bundle-unverifiable");
    }

    @Test
    void bytesThatDoNotHashToTheOffersName_areRefused_beforeGitRuns() {
        var refused = prepare(bundle, "f".repeat(64), head, directory.resolve("ws/t-6"));

        assertThat(cause(refused)).isInstanceOf(SourceError.HashMismatch.class);
        assertThat(((SourceError) cause(refused)).reason()).isEqualTo("bundle-hash-mismatch");
        assertThat(gitCalls).isEmpty();
    }

    @Test
    void aFetchThatFails_isRefusedNamed() {
        var refused = unguarded(sha -> SourceError.NotFetched.notFetched(sha, "404").result(), counting(), mirror)
                                     .prepare("a".repeat(64), head, directory.resolve("ws/t-7"));

        assertThat(cause(refused)).isInstanceOf(SourceError.NotFetched.class);
        assertThat(gitCalls).isEmpty();
    }

    @Test
    void bytesThatAreNoBundle_areRefusedAsUnverifiable_withNothingMade() throws Exception {
        var junk = "not a bundle".getBytes();
        var workspace = directory.resolve("ws/t-8");
        var refused = prepare(junk, sha256(junk), head, workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.Unverifiable.class);
        assertThat(Files.exists(workspace)).isFalse();
    }

    @Test
    void aHeadThatMismatchesAfterTheAdd_isRefused_andLeavesNoWorktreeAndTheSameIdSucceedsOnRetry() throws Exception {
        var workspace = directory.resolve("ws/t-10");
        var refused = prepareWith(lying("rev-parse", CommandOutput.commandOutput(0, "f".repeat(40) + "\n")), workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.WorkspaceWrong.class);
        assertNothingLeft(workspace);
        assertRetrySucceeds(workspace);
    }

    @Test
    void aDirtyReadBack_isRefused_andLeavesNoWorktreeAndTheSameIdSucceedsOnRetry() throws Exception {
        var workspace = directory.resolve("ws/t-11");
        var refused = prepareWith(lying("status", CommandOutput.commandOutput(0, " M a.txt\n")), workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.WorkspaceWrong.class);
        assertNothingLeft(workspace);
        assertRetrySucceeds(workspace);
    }

    @Test
    void aReadBackThatCannotRun_isRefused_andLeavesNoWorktreeAndTheSameIdSucceedsOnRetry() throws Exception {
        var workspace = directory.resolve("ws/t-12");
        var refused = prepareWith(lying("rev-parse", CommandOutput.commandOutput(1, "fatal: simulated\n")), workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.WorkspaceWrong.class);
        assertNothingLeft(workspace);
        assertRetrySucceeds(workspace);
    }

    @Test
    void aFailedAdd_isRefused_andLeavesNoWorktreeAndTheSameIdSucceedsOnRetry() throws Exception {
        var workspace = directory.resolve("ws/t-13");
        var refused = prepareWith(lying("add", CommandOutput.commandOutput(128, "fatal: simulated after the add\n")), workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertNothingLeft(workspace);
        assertRetrySucceeds(workspace);
    }

    @Test
    void aSubmittedShaThatIsNotFortyLowercaseHex_isRefusedBeforeAnyFetchOrGitArgv() {
        for (var bad : List.of(head.toUpperCase(), head.substring(0, 39), "--upload-pack=touch-x", head + "0", "")) {
            var refused = prepare(bundle, sha256(bundle), bad, directory.resolve("ws/t-14"));

            assertThat(((SourceError) cause(refused)).reason()).as("sha '" + bad + "'").isEqualTo("head-invalid");
        }
        assertThat(gitCalls).as("git never ran").isEmpty();
        assertThat(fetched).as("nothing was fetched").isEmpty();
    }

    @Test
    void everyGitCallRunsUnderThePinnedEnvironmentAndOptions() {
        var made = prepare(bundle, sha256(bundle), head, directory.resolve("ws/t-15"));

        assertThat(made.isSuccess()).as(describe(made)).isTrue();
        assertThat(gitCalls).isNotEmpty().allSatisfy(call -> assertThat(call).startsWith("env -i ")
                                                                           .contains(" GIT_CONFIG_NOSYSTEM=1 ")
                                                                           .contains(" GIT_CONFIG_GLOBAL=/dev/null ")
                                                                           .contains(" LC_ALL=C ")
                                                                           .contains(" -c core.hooksPath=/dev/null ")
                                                                           .contains(" -c transfer.fsckObjects=true ")
                                                                           .contains(" -c core.fsmonitor=false ")
                                                                           .contains(" -c gc.autoDetach=false "));
    }

    /// temper#589: git's own cleanup ends before the fetch that starts it does, so it lies inside the mirror's exclusion and no worktree is added beside it. A detached cleanup
    /// would skip its work for a day because of the `gc.log` an earlier failure left; real git shows here that this one does not.
    @Test
    void theCleanupThatAFetchStarts_isDoneWhenThePreparationReturns_andAnOldFailureDoesNotStopIt() throws Exception {
        // a newer git (seen: 2.54, and 2.56 on GitHub's runner) repacks geometrically by itself and knows no pack limit; told to, it runs `gc` as the hosts' 2.43 does
        git(mirror, "config", "maintenance.strategy", "gc");
        git(mirror, "config", "gc.autoPackLimit", "1");
        git(mirror, "config", "fetch.unpackLimit", "1");
        git(work, "branch", "second", "HEAD~1");
        git(mirror, "fetch", "-q", work.toString(), "second:refs/heads/second");
        Files.writeString(mirror.resolve("gc.log"), "fatal: bad object worktrees/x/HEAD\n");
        assertThat(packs()).as("before").isEqualTo(1);

        var made = prepare(bundle, sha256(bundle), head, directory.resolve("ws/t-15b"));

        assertThat(made.isSuccess()).as(describe(made)).isTrue();
        assertThat(packs()).as("the bundle's pack and the older one are one pack now").isEqualTo(1);
        assertThat(mirror.resolve("gc.log")).doesNotExist();
    }

    private long packs() throws IOException {
        try (var files = Files.list(mirror.resolve("objects/pack"))) {
            return files.filter(file -> file.toString().endsWith(".pack")).count();
        }
    }

    @Test
    void aHookOfTheMirror_doesNotRunWhenTheWorktreeIsAdded() throws Exception {
        var marker = directory.resolve("hook-ran");
        var hook = mirror.resolve("hooks/post-checkout");

        Files.createDirectories(hook.getParent());
        Files.writeString(hook, "#!/bin/sh\ntouch '" + marker + "'\n");
        assertThat(hook.toFile().setExecutable(true)).isTrue();

        var made = prepare(bundle, sha256(bundle), head, directory.resolve("ws/t-16"));

        assertThat(made.isSuccess()).as(describe(made)).isTrue();
        assertThat(Files.exists(marker)).as("the post-checkout hook of the mirror ran").isFalse();
    }

    @Test
    void aHeadListThatIsNotExactlyOneRecord_isUnverifiable_notReadAsAHead() {
        var workspace = directory.resolve("ws/t-17");
        var refused = prepareWith(lying("list-heads", CommandOutput.commandOutput(0, head + " HEAD\nextra\n")), workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.Unverifiable.class);
        assertThat(Files.exists(workspace)).isFalse();
    }

    @Test
    void aVerifyRefusalThatOnlyMentionsAPrerequisite_isUnverifiable_notABaseMissing() {
        var workspace = directory.resolve("ws/t-18");
        var refused = prepareWith(lying("verify", CommandOutput.commandOutput(1, "error: the word prerequisite appears in some other refusal\n")),
                                  workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.Unverifiable.class);
    }

    @Test
    void aWorktreeThatCannotBeRemoved_keepsTheOriginalRefusalNamed_andTheRetryAtThatIdFailsAtItsAdd() throws Exception {
        var workspace = directory.resolve("ws/t-19");
        var refused = prepareWith(refusing(lying("status", CommandOutput.commandOutput(0, " M a.txt\n")), "remove"), workspace);

        assertThat(cause(refused)).as("the refusal that caused the removal is the one named").isInstanceOf(SourceError.WorkspaceWrong.class);

        var again = prepare(bundle, sha256(bundle), head, workspace);

        assertThat(cause(again)).as("the leftover worktree is never a silent success").isInstanceOf(SourceError.NotMade.class);
    }

    /// temper#567: each way a scoped call can end without an answer of git, at the three steps whose non-zero exit is itself an answer.
    @Test
    void catFileThatNeverAnswered_isNotMade_neverAnAbsentCommit() {
        for (var end : NO_ANSWERS) {
            var workspace = directory.resolve("ws/t-20-" + end.exit());
            var refused = unguarded(fetching(bundle), scopedExcept("cat-file", end), mirror).fromSha(head, workspace);

            assertNotMade(refused, end);
        }
    }

    @Test
    void bundleVerifyThatNeverAnswered_isNotMade_neverAMissingPrerequisite() {
        for (var end : NO_ANSWERS) {
            assertNotMade(prepareWith(scopedExcept("verify", end), directory.resolve("ws/t-21-" + end.exit())), end);
        }
    }

    @Test
    void worktreeAddThatNeverAnswered_isNotMade() {
        for (var end : NO_ANSWERS) {
            assertNotMade(prepareWith(scopedExcept("add", end), directory.resolve("ws/t-22-" + end.exit())), end);
        }
    }

    private record NoAnswer(int exit, String output, String named) {}

    private static final List<NoAnswer> NO_ANSWERS = List.of(new NoAnswer(1, "Failed to connect to bus\n", "was not started in its scope"),
                                                             new NoAnswer(137, "temper-git-entered\n", "ran out of its memory limit of 512 MiB"),
                                                             new NoAnswer(139, "temper-git-entered\n", "was killed by signal 11"));

    private static void assertNotMade(Result<Path> refused, NoAnswer end) {
        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(cause(refused).message()).contains(end.named());
    }

    /// A scoped runner over real git (the scope's own vector is stripped and the marker printed for it), except that the call holding `verb` ends as `end`.
    private ScopedGit scopedExcept(String verb, NoAnswer end) {
        var real = counting();
        SeenEnvironment inner = (argv, environment) -> argv.contains(verb)
                                                       ? Result.success(CommandOutput.commandOutput(end.exit(), end.output()))
                                                       : real.run(argv.subList(argv.lastIndexOf("git"), argv.size()), environment)
                                                             .map(answer -> CommandOutput.commandOutput(answer.exit(), "temper-git-entered\n" + answer.output()));

        return ScopedGit.scopedGit(inner, 512L * 1024 * 1024, "1234");
    }

    private Result<Path> prepareWith(CommandRunner runner, Path workspace) {
        return unguarded(fetching(bundle), runner, mirror).prepare(sha256(bundle), head, workspace);
    }

    /// The real runner, except that the call whose argv holds `verb` answers `lie` after it ran for real (so a worktree add still adds).
    private SeenEnvironment lying(String verb, CommandOutput lie) {
        var real = counting();

        return (argv, environment) -> {
            var answer = real.run(argv, environment);

            return argv.contains(verb) ? Result.success(lie) : answer;
        };
    }

    /// `inner`, except that the call whose argv holds `verb` is never run and fails (exit 1).
    private static SeenEnvironment refusing(CommandRunner inner, String verb) {
        return (argv, environment) -> argv.contains(verb) ? Result.success(CommandOutput.commandOutput(1, "fatal: simulated refusal\n")) : inner.run(argv, environment);
    }

    private void assertNothingLeft(Path workspace) throws Exception {
        assertThat(Files.exists(workspace)).as("the workspace directory is gone").isFalse();
        assertThat(git(mirror, "worktree", "list", "--porcelain")).as("the mirror lists no worktree of the ticket").doesNotContain("/ws/" + workspace.getFileName());
    }

    private void assertRetrySucceeds(Path workspace) {
        var again = prepare(bundle, sha256(bundle), head, workspace);

        assertThat(again.isSuccess()).as("retry at the same id: " + describe(again)).isTrue();
    }

    private Result<Path> prepare(byte[] content, String named, String submitted, Path workspace) {
        return unguarded(fetching(content), counting(), mirror).prepare(named, submitted, workspace);
    }

    private SourceFetch fetching(byte[] content) {
        return sha -> {
            fetched.add(sha);

            return Result.success(content);
        };
    }

    private SeenEnvironment counting() {
        var real = HostAdapters.boundedRunner(Duration.ofMinutes(2));

        return (argv, environment) -> {
            gitCalls.add(String.join(" ", RendersEnvironment.shown(argv, environment)));

            return real.run(argv, environment);
        };
    }

    private static Cause cause(Result<Path> result) {
        assertThat(result.isFailure()).as("expected a refusal, got " + describe(result)).isTrue();

        return result.fold(failure -> failure, _ -> null);
    }

    private static String describe(Result<Path> result) {
        return result.fold(Cause::message, Path::toString);
    }

    /// The product's own git fetches into this mirror without the fixture's `-c` flags: its detached maintenance would write below `directory` while JUnit deletes it (#288).
    private static void quiet(Path repository) throws Exception {
        git(repository, "config", "gc.auto", "0");
        git(repository, "config", "maintenance.auto", "false");
        git(repository, "config", "gc.autoDetach", "false");
    }

    private Path bareMirrorHolding(String commit) throws Exception {
        var bare = directory.resolve("mirror.git");

        git(directory, "init", "-q", "--bare", bare.toString());
        git(work, "branch", "at-base", commit);
        git(bare, "fetch", "-q", work.toString(), "at-base:refs/heads/main");

        return bare;
    }

    private boolean has(Path repository, String commit) throws Exception {
        var process = new ProcessBuilder("git", "-C", repository.toString(), "cat-file", "-e", commit + "^{commit}").redirectErrorStream(true).start();

        process.getInputStream().readAllBytes();
        return process.waitFor() == 0;
    }

    private String commit(String message) throws Exception {
        git(work, "add", "-A");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message);

        return git(work, "rev-parse", "HEAD").strip();
    }

    private static String git(Path in, String... args) throws IOException, InterruptedException {
        return new String(gitBytes(in, args));
    }

    private static byte[] gitBytes(Path in, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", in.toString(),
                                                                // #288: no background git (maintenance, gc --auto) in a fixture repo
                                                                "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = process.getInputStream().readAllBytes();
        var errors = new String(process.getErrorStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + errors).isZero();
        return output;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /// A workspace maker that neither excludes nor clears (`MirrorCareTest` pins those).
    private static SourceWorkspace unguarded(SourceFetch fetch, CommandRunner git, Path mirror) {
        return SourceWorkspace.sourceWorkspace(fetch, git, mirror, MirrorCare.untouched(), mirror.toString());
    }
}

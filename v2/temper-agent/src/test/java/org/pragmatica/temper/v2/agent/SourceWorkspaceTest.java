package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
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
        var refused = SourceWorkspace.sourceWorkspace(fetching(bundle), counting(), empty).prepare(sha256(bundle), head, workspace);

        assertThat(cause(refused)).isInstanceOf(SourceError.BaseMissing.class);
        assertThat(((SourceError) cause(refused)).reason()).isEqualTo("base-missing");
        assertThat(Files.exists(workspace)).isFalse();
        assertThat(has(empty, head)).isFalse();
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
        var refused = SourceWorkspace.sourceWorkspace(sha -> SourceError.NotFetched.notFetched(sha, "404").result(), counting(), mirror)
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

    private Result<Path> prepare(byte[] content, String named, String submitted, Path workspace) {
        return SourceWorkspace.sourceWorkspace(fetching(content), counting(), mirror).prepare(named, submitted, workspace);
    }

    private SourceFetch fetching(byte[] content) {
        return sha -> {
            fetched.add(sha);

            return Result.success(content);
        };
    }

    private CommandRunner counting() {
        var real = HostAdapters.processRunner();

        return argv -> {
            gitCalls.add(String.join(" ", argv));

            return real.run(argv);
        };
    }

    private static Cause cause(Result<Path> result) {
        assertThat(result.isFailure()).as("expected a refusal, got " + describe(result)).isTrue();

        return result.fold(failure -> failure, _ -> null);
    }

    private static String describe(Result<Path> result) {
        return result.fold(Cause::message, Path::toString);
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
        var command = new ArrayList<String>(List.of("git", "-C", in.toString()));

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
}

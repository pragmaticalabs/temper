package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.JobSources;
import org.pragmatica.temper.v2.agent.adapter.MirrorCare;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Environment;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.agent.unit.PrepareExits;
import org.pragmatica.temper.v2.agent.unit.PrepareState;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;

/// #550: only a regular file in the tree of the submitted sha is ever run. The preparation asks the commit itself, with the real git, and a path that is anything else there fails it by name; the
/// ticket is then sealed refused with no unit started (the last two tests drive the poll loop).
class ScriptFileCheckedBeforeTheStartTest {
    private static final String REPO = "pragmaticalabs/temper";
    private static final TicketId ID = TicketId.fromWire("t00000000001");
    private static final int SECONDS = 30;

    @TempDir
    Path directory;

    private Path work;
    private String base;
    private String head;

    @BeforeEach
    void repositories() throws Exception {
        work = Files.createDirectories(directory.resolve("work"));
        git(work, "init", "-q", "-b", "main");
        Files.createDirectories(work.resolve("ci/dir"));
        Files.writeString(work.resolve("ci/run.sh"), "exit 0\n");
        Files.writeString(work.resolve("ci/dir/x.sh"), "exit 0\n");
        Files.writeString(work.resolve("ci/swapped.sh"), "exit 0\n");
        Files.writeString(work.resolve("ci/gone.sh"), "exit 0\n");
        base = commit("base");
        Files.delete(work.resolve("ci/gone.sh"));
        Files.delete(work.resolve("ci/swapped.sh"));
        Files.createSymbolicLink(work.resolve("ci/swapped.sh"), Path.of("run.sh"));
        Files.createSymbolicLink(work.resolve("linked"), Path.of("ci"));
        git(work, "add", "-A");
        git(work, "update-index", "--add", "--cacheinfo", "160000," + base + ",sub");
        head = committed("head");

        var mirror = directory.resolve("mirror/" + REPO + ".git");

        Files.createDirectories(mirror);
        git(mirror, "init", "-q", "--bare");
        git(mirror, "fetch", "-q", work.toString(), "main:refs/heads/main");
    }

    @Test
    void aRegularFileOfTheCommit_isPrepared() throws Exception {
        assertThat(prepared(head, "ci/run.sh", "ci/absent-argument")).isInstanceOf(PrepareState.Ready.class);
    }

    @Test
    void aSymlink_isRefusedByName_evenOneToARegularFile() throws Exception {
        assertRefused(prepared(head, "ci/swapped.sh"), "script-symlink: ci/swapped.sh");
    }

    @Test
    void aDirectory_aSubmodule_andAnAbsentPath_areRefusedByName() throws Exception {
        assertRefused(prepared(head, "ci/dir"), "script-directory: ci/dir");
        assertRefused(prepared(head, "sub"), "script-submodule: sub");
        assertRefused(prepared(head, "ci/never.sh"), "script-absent: ci/never.sh");
    }

    @Test
    void aFileReachedThroughASymlinkedDirectory_isAbsentFromTheCommit() throws Exception {
        assertRefused(prepared(head, "linked/run.sh"), "script-absent: linked/run.sh");
    }

    @Test
    void thePathIsReadAtTheSubmittedSha_notAtAnother() throws Exception {
        assertRefused(prepared(head, "ci/gone.sh"), "script-absent: ci/gone.sh");
        assertThat(prepared(base, "ci/gone.sh")).isInstanceOf(PrepareState.Ready.class);
        assertThat(prepared(base, "ci/swapped.sh")).isInstanceOf(PrepareState.Ready.class);
    }

    @Test
    void thePathIsNoPattern() throws Exception {
        assertRefused(prepared(head, "ci/*.sh"), "script-absent: ci/*.sh");
    }

    /// A listing git could not print is the host's trouble, not the commit's answer: the ticket may run again, and still nothing starts.
    @Test
    void aListingGitCannotPrint_isTransient_andNeverReadAsARegularFile() throws Exception {
        var real = HostAdapters.boundedRunner(Duration.ofMinutes(1));
        var state = state(spec(head, JobKind.SCRIPT, "ci/run.sh"), new CommandRunner() {
            @Override
            public Result<CommandOutput> run(List<String> argv) {
                return real.run(argv);
            }

            @Override
            public Result<CommandOutput> run(List<String> argv, Environment environment) {
                return argv.contains("ls-tree")
                       ? Result.success(CommandOutput.commandOutput(128, "fatal: unable to read tree"))
                       : real.run(argv, environment);
            }
        });

        assertThat(state).isInstanceOfSatisfying(PrepareState.Failed.class, failed -> {
            assertThat(failed.cause()).isInstanceOf(SourceError.NotMade.class);
            assertThat(failed.cause().message()).contains("fatal: unable to read tree");
            assertThat(PrepareExits.exitOf(failed.cause())).isEqualTo(PrepareExits.RERUNNABLE);
        });
    }

    @Test
    void theArgumentsOfAnotherKindAreNoPath() throws Exception {
        assertThat(state(spec(head, JobKind.BUILD, "verify"))).isInstanceOf(PrepareState.Ready.class);
    }

    @Test
    void aRefusedFile_sealsTheTicketRefused_andStartsNoUnit(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).listing("120000 blob " + "b".repeat(40) + "\tci/run.sh\0")) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedScript(StartPathFixture.ID, List.of("ci/run.sh"));
            assertThat(StartPathFixture.pollsUntil(loop, () -> wiring.has(StartPathFixture.ID, BookPaths.DURABLE) || !path.started.isEmpty(), SECONDS)).isTrue();

            assertThat(path.started).as("nothing runs").isEmpty();
            var record = StartPathFixture.recordOf(wiring);

            assertThat(StartPathFixture.verdictOf(record)).isEqualTo("REFUSED(agent-failed)");
            assertThat(record.findingsAbsent().map(absent -> absent.reason()).or("")).startsWith("no run: ").contains("script-symlink: ci/run.sh");
        }
    }

    @Test
    void aRegularFile_startsTheUnitWithItsPathAndArguments(@TempDir Path root, @TempDir Path state, @TempDir Path quiet) throws Exception {
        try (var path = new StartPathFixture(root).listing("100644 blob " + "b".repeat(40) + "\tci/run.sh\0")) {
            var wiring = path.wiring(state);
            var loop = path.loop(wiring, quiet, new ArrayList<>());

            wiring.grantedScript(StartPathFixture.ID, List.of("ci/run.sh", "$HOME"));
            assertThat(StartPathFixture.pollsUntil(loop, () -> !path.started.isEmpty(), SECONDS)).as("the unit starts").isTrue();

            assertThat(path.started.getFirst()).contains(" --script ").endsWith(" -- ci/run.sh $$HOME");
            assertThat(path.git).as("the commit was asked at the spec's sha").anyMatch(call -> call.contains("ls-tree") && call.endsWith(StartPathFixture.HEAD + " -- ci/run.sh"));
        }
    }

    /// The refusal is the ticket's own: named, and terminal, because no host and no retry makes the commit hold another file.
    private static void assertRefused(PrepareState state, String named) {
        assertThat(state).as("expected a refusal: " + named).isInstanceOfSatisfying(PrepareState.Failed.class, failed -> {
            assertThat(failed.cause().message()).contains(named);
            assertThat(failed.cause()).isInstanceOf(ScriptFile.Unusable.class);
            assertThat(PrepareExits.exitOf(failed.cause())).isEqualTo(PrepareExits.TERMINAL);
        });
    }

    private PrepareState prepared(String sha, String... args) throws Exception {
        return state(spec(sha, JobKind.SCRIPT, args));
    }

    private static Spec spec(String sha, JobKind kind, String... args) {
        return Spec.spec(REPO, sha, kind, List.of(args), List.of(), List.of(), Option.some(2), 1, false, List.of(), false, NetMode.HOST, Option.some(600), Option.none()).unwrap();
    }

    /// The end of one preparation of a sha source, by the real git: a fresh maker each time, so a second call prepares again.
    private PrepareState state(Spec spec) throws Exception {
        return state(spec, HostAdapters.boundedRunner(Duration.ofMinutes(1)));
    }

    private PrepareState state(Spec spec, CommandRunner git) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            var sources = JobSources.jobSources(_ -> SourceError.NotFetched.notFetched("none", "a sha source has no bundle").result(), git,
                                                MirrorCare.untouched(), directory.resolve("mirror"), directory.resolve("ws"), directory.resolve("jobs"), Duration.ofMinutes(2), HostClock.system(), executor);

            sources.begin(ID, spec, Option.none()).onFailure(ScriptFileCheckedBeforeTheStartTest::unexpected);
            executor.shutdown();
            assertThat(executor.awaitTermination(SECONDS, TimeUnit.SECONDS)).as("the preparation ends").isTrue();

            return sources.state(ID);
        }
    }

    private static void unexpected(Cause cause) {
        org.junit.jupiter.api.Assertions.fail(cause.message());
    }

    private String commit(String message) throws Exception {
        git(work, "add", "-A");

        return committed(message);
    }

    private String committed(String message) throws Exception {
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message);

        return git(work, "rev-parse", "HEAD").strip();
    }

    private static String git(Path in, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", in.toString(), "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();
        return output;
    }
}

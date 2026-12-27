package org.pragmatica.temper.v2.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.MirrorFetch;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;

import static org.assertj.core.api.Assertions.assertThat;

/// The clones of the listed repositories, with real git. The listed address is https, as the controller demands; the runner of the test puts a local
/// repository in its place. Breaking inputs: a clone that fails, a half clone left by a killed agent, a name in another case.
class MirrorFetchTest {
    private static final Repo TOOL = Repo.repo("acme/tool", "https://git.example.org/acme/tool.git");
    private static final Repo GONE = Repo.repo("acme/gone", "https://git.example.org/acme/gone.git");

    @TempDir
    Path directory;

    private Path root;
    private String head;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SteppedClock clock = new SteppedClock(Instant.parse("2026-12-27T15:00:00Z"));
    private final List<List<String>> commands = new CopyOnWriteArrayList<>();
    private final List<String> alarms = new ArrayList<>();
    private final List<String> cleared = new ArrayList<>();
    private MirrorFetch fetch;

    @BeforeEach
    void theRepository() throws Exception {
        var work = Files.createDirectories(directory.resolve("remote/acme/tool.git"));

        root = Files.createDirectories(directory.resolve("agent"));
        git(work, "init", "-q", "-b", "main");
        Files.writeString(work.resolve("a.txt"), "a\n");
        git(work, "add", "a.txt");
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.org", "commit", "-q", "-m", "a");
        head = git(work, "rev-parse", "HEAD").strip();
        fetch = MirrorFetch.mirrorFetch(root, local(), worker, clock,
                                        alarm -> alarms.add(alarm.step() + ": " + alarm.cause().message()), cleared::add);
    }

    @AfterEach
    void theWorkerEnds() {
        worker.shutdownNow();
    }

    /// Real git, with `directory/remote/` where the address names the server.
    private CommandRunner local() {
        var runner = HostAdapters.boundedRunner(Duration.ofMinutes(1));

        return argv -> {
            commands.add(argv);
            return runner.run(argv.stream().map(part -> part.replace("https://git.example.org/", directory.resolve("remote") + "/")).toList());
        };
    }

    private static String git(Path in, String... arguments) throws Exception {
        var argv = new ArrayList<>(List.of("git", "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));
        argv.addAll(List.of(arguments));
        var builder = new ProcessBuilder(argv).directory(in.toFile()).redirectErrorStream(true);
        builder.environment().keySet().removeIf(key -> key.startsWith("GIT_"));
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        return output;
    }

    /// One poll, and the end of the clone it started.
    private void polled(Repo... listed) throws Exception {
        fetch.follow(List.of(listed));
        worker.submit(() -> {}).get(60, TimeUnit.SECONDS);
    }

    private Path mirror(String name) {
        return root.resolve("mirror").resolve(name + ".git");
    }

    @Test
    void aListedRepository_isClonedWhole_andNotAgain() throws Exception {
        polled(TOOL);
        polled(TOOL);

        assertThat(git(mirror("acme/tool"), "rev-parse", "refs/heads/main").strip()).isEqualTo(head);
        assertThat(commands).hasSize(1);
        assertThat(alarms).isEmpty();
    }

    @Test
    void aMirrorInAnotherCase_isTheSameRepository() throws Exception {
        Files.createDirectories(mirror("Acme/Tool"));

        polled(TOOL);

        assertThat(commands).isEmpty();
    }

    @Test
    void whatAKilledCloneLeft_isDeletedFirst() throws Exception {
        Files.createDirectories(root.resolve("clone/made.git/objects"));
        Files.writeString(root.resolve("clone/made.git/HEAD"), "half");

        polled(TOOL);

        assertThat(git(mirror("acme/tool"), "rev-parse", "refs/heads/main").strip()).isEqualTo(head);
    }

    @Test
    void aFailedClone_isAnAlarm_leavesNoMirror_holdsUpNoOther_andWaitsFiveMinutes() throws Exception {
        polled(GONE, TOOL);
        polled(GONE, TOOL);
        polled(GONE, TOOL);

        assertThat(alarms).singleElement().asString().startsWith("clone: acme/gone: git exit 128: ").contains("fatal: ").doesNotContain("\n");
        assertThat(mirror("acme/gone")).doesNotExist();
        assertThat(mirror("acme/tool")).exists();
        assertThat(commands).hasSize(2);

        clock.advance(Duration.ofMinutes(5));
        polled(GONE, TOOL);

        assertThat(commands).hasSize(3);
    }

    @Test
    void theAlarmEnds_whenTheRepositoryIsNoLongerListed() throws Exception {
        polled(GONE);
        polled(GONE);
        assertThat(cleared).isEmpty();

        polled();

        assertThat(cleared).containsExactly("clone");
    }

    @Test
    void aNameThatLeavesTheMirrorDirectory_runsNoGit() throws Exception {
        polled(Repo.repo("../..", "https://git.example.org/x"));
        polled(Repo.repo("../..", "https://git.example.org/x"));

        assertThat(commands).isEmpty();
    }

    @Test
    void aMirrorNoLongerListed_stays() throws Exception {
        polled(TOOL);
        polled();

        assertThat(mirror("acme/tool")).exists();
    }
}

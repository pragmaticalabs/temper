package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.adapter.Failures;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.adapter.MirrorCare;
import org.pragmatica.temper.v2.agent.adapter.ScopedGit;
import org.pragmatica.temper.v2.agent.source.SourceFetch;
import org.pragmatica.temper.v2.agent.unit.PrepareExits;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.agent.adapter.SourceWorkspace;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.source.SourceError;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;


/// temper#567 2b: what a killed git leaves in the mirror, and the clearing and proof that follow. Real git; the two `systemctl` calls on the slice
/// are answered by the test (a test job has no user manager).
class MirrorCareTest {
    private static final String REPO = "acme/app";
    private static final String EMPTY_SLICE = "ActiveState=inactive\nTasksCurrent=[not set]\n";

    @TempDir
    Path directory;

    private Path work;
    private Path mirror;
    private String base;
    private String head;
    private byte[] bundle;
    private final List<List<String>> hostCommands = new CopyOnWriteArrayList<>();
    private final List<List<String>> gitCommands = new CopyOnWriteArrayList<>();
    private final Failures failures = Failures.failures();
    private final SteppedClock clock = new SteppedClock(Instant.parse("2026-12-24T15:00:00Z"));
    private MirrorCare care;

    @BeforeEach
    void repositories() throws Exception {
        work = directory.resolve("work");
        mirror = directory.resolve("mirror/acme/app.git");
        Files.createDirectories(work);
        Files.createDirectories(mirror.getParent());
        git(work, "init", "-q", "-b", "main");
        base = commit("a.txt", "base\n");
        git(directory, "clone", "-q", "--mirror", work.toString(), mirror.toString());
        quiet(mirror);
        head = commit("b.txt", "head\n");
        git(work, "bundle", "create", "-q", directory.resolve("b.bundle").toString(), base + "..HEAD");
        bundle = Files.readAllBytes(directory.resolve("b.bundle"));
        git(work, "reset", "-q", "--hard", base);
        care = MirrorCare.mirrorCare(slice(0, EMPTY_SLICE), "1000", failures, clock);
    }

    @Test
    void refLocksOfAKilledStep_areRemoved_andTheNextPreparationSucceeds() throws Exception {
        var refLock = plant(mirror.resolve("refs/srcb/" + head + ".lock"));
        var branchLock = plant(mirror.resolve("refs/heads/main.lock"));
        var headLock = plant(mirror.resolve("HEAD.lock"));
        var packedLock = plant(mirror.resolve("packed-refs.lock"));
        var maintenanceLock = plant(mirror.resolve("objects/maintenance.lock"));
        var oldBundle = plant(mirror.resolve("bundle-123.bundle"));

        var killed = prepare(killing("bundle"), directory.resolve("ws/t-1"));

        assertThat(cause(killed)).isInstanceOf(SourceError.NotMade.class);
        assertThat(List.of(refLock, branchLock, headLock, packedLock, maintenanceLock, oldBundle)).noneMatch(Files::exists);
        assertThat(prepare(real(), directory.resolve("ws/t-2")).isSuccess()).isTrue();
    }

    @Test
    void anOrdinaryExitOfGit_isNotFollowedByTheClearing() throws Exception {
        var lock = plant(mirror.resolve("refs/srcb/" + head + ".lock"));

        var refused = prepare(real(), directory.resolve("ws/t-1"));

        assertThat(refused.isFailure()).isTrue();
        assertThat(hostCommands).isEmpty();
        assertThat(lock).exists();
    }

    @Test
    void aLockedHalfWorktree_withItsGitFile_isRemoved_andThePreparationSucceeds() throws Exception {
        var workspace = halfWorktree("t-3");

        assertThat(discardedThenPrepared(workspace).isSuccess()).isTrue();
    }

    @Test
    void aLockedHalfWorktree_withoutItsGitFile_isRemoved_andThePreparationSucceeds() throws Exception {
        var workspace = halfWorktree("t-4");

        Files.delete(workspace.resolve(".git"));

        assertThat(discardedThenPrepared(workspace).isSuccess()).isTrue();
    }

    @Test
    void theFilesOfAKilledMaintenance_areRemoved() throws Exception {
        var left = new ArrayList<Path>();
        for (var name : List.of("packed-refs.new",
                                "gc.pid",
                                "gc.pid.lock",
                                "gc.log.lock",
                                "objects/info/commit-graph.lock",
                                "objects/info/commit-graphs/commit-graph-chain.lock",
                                "objects/pack/multi-pack-index.lock")) {
            left.add(plant(mirror.resolve(name)));
        }

        var cleared = care.cleared(mirror, Option.none());

        assertThat(cleared.isSuccess()).isTrue();
        assertThat(left).noneMatch(Files::exists);
        assertThat(failures.listed()).isEmpty();
    }

    /// The names as a host showed them after a kill in the middle of a repack (git 2.43): git keeps them through the next whole cleanup.
    @Test
    void theHalfWrittenPacksOfAKilledGit_areRemoved_andNoFinishedPackIs() throws Exception {
        git(mirror, "repack", "-q", "-a", "-d");
        var left = new ArrayList<Path>();
        for (var name : List.of("tmp_pack_ZbOlkh",
                                "tmp_idx_gNlE9P",
                                "tmp_rev_a1B2c3",
                                ".tmp-4711-pack-" + head + ".pack",
                                ".tmp-4711-pack-" + head + ".idx")) {
            left.add(plant(mirror.resolve("objects/pack").resolve(name)));
        }
        var elsewhere = plant(mirror.resolve("objects/tmp_pack_ZbOlkh"));
        var finished = packs();

        var cleared = care.cleared(mirror, Option.none());

        assertThat(cleared.isSuccess()).as(String.valueOf(cleared)).isTrue();
        assertThat(left).noneMatch(Files::exists);
        assertThat(elsewhere).as("only in objects/pack").exists();
        assertThat(finished).isNotEmpty().allMatch(Files::exists);
        assertThat(prepare(real(), directory.resolve("ws/t-14")).isSuccess()).isTrue();
    }

    @Test
    void anUnknownLock_staysAndIsNamed() throws Exception {
        var unknown = plant(mirror.resolve("config.lock"));
        var headLock = plant(mirror.resolve("HEAD.lock"));

        var refused = care.cleared(mirror, Option.none());

        assertThat(cause(refused).message()).contains("config.lock");
        assertThat(unknown).exists();
        assertThat(headLock).doesNotExist();
    }

    @Test
    void theIndexLockOfAnotherTicket_survives_andThatOfThisTicketIsRemoved() throws Exception {
        var other = plant(mirror.resolve("worktrees/other/index.lock"));
        var own = plant(mirror.resolve("worktrees/t-5/index.lock"));

        var cleared = care.cleared(mirror, Option.some(directory.resolve("ws/t-5")));

        assertThat(cleared.isSuccess()).isTrue();
        assertThat(other).exists();
        assertThat(own).doesNotExist();
    }

    @Test
    void theClearing_stopsTheSlice_thenReadsIt() {
        care.cleared(mirror, Option.none());

        assertThat(hostCommands).containsExactly(List.of("systemctl", "--user", "stop", "temper-git.slice"),
                                                 List.of("systemctl",
                                                         "--user",
                                                         "show",
                                                         "temper-git.slice",
                                                         "--property=ActiveState",
                                                         "--property=TasksCurrent"));
    }

    @Test
    void aSliceThatIsNotEmpty_blocksTheRemoval() throws Exception {
        assertNothingRemoved(slice(0, "ActiveState=active\nTasksCurrent=2\n"));
        assertNothingRemoved(slice(0, "ActiveState=active\nTasksCurrent=0\n"));
        assertNothingRemoved(slice(0, "ActiveState=inactive\nTasksCurrent=1\n"));
    }

    @Test
    void aSliceThatCannotBeRead_blocksTheRemoval() throws Exception {
        assertNothingRemoved(slice(1, "Failed to connect to bus\n"));
    }

    @Test
    void aClearingThatWasRefused_isOwed_andNoGitRunsBeforeIt() throws Exception {
        var lock = plant(mirror.resolve("HEAD.lock"));
        var shown = new AtomicReference<>("ActiveState=active\nTasksCurrent=2\n");
        care = MirrorCare.mirrorCare(argv -> slice(0, shown.get()).run(argv), "1000", failures, clock);
        prepare(killing("bundle"), directory.resolve("ws/t-10"));
        gitCommands.clear();

        var refused = prepare(real(), directory.resolve("ws/t-11"));

        assertThat(cause(refused).message()).contains("not empty");
        assertThat(gitCommands).isEmpty();
        assertThat(lock).exists();
        shown.set(EMPTY_SLICE);
        assertThat(prepare(real(), directory.resolve("ws/t-12"))).as("the owed clearing leaves the bundle of this preparation alone")
                                                                 .matches(Result::isSuccess);
        assertThat(lock).doesNotExist();
    }

    @Test
    void aClearingRefusedForTwoTickets_alarmsToDrainTheHost_andTheAlarmGoesWithTheClearing() throws Exception {
        var unknown = plant(mirror.resolve("config.lock"));
        prepare(killing("bundle"), directory.resolve("ws/t-20"));
        var afterOne = failures.listed();

        var refused = prepare(real(), directory.resolve("ws/t-21"));

        assertThat(cause(refused).message()).contains("config.lock");
        assertThat(PrepareExits.exitOf(cause(refused))).isEqualTo(Exit.Lost.lost(LostReason.START_FAILED));
        assertThat(afterOne).as("one ticket may meet a slice that is still ending").isEmpty();
        assertThat(failures.listed()).singleElement(STRING)
                                     .contains("drain this host now", mirror.getFileName().toString(), "config.lock");
        Files.delete(unknown);
        assertThat(prepare(real(), directory.resolve("ws/t-22")).isSuccess()).isTrue();
        assertThat(failures.listed()).isEmpty();
    }

    @Test
    void refusedClearings_withASuccessBetweenThem_doNotAlarm() {
        var shown = new AtomicReference<>("ActiveState=active\nTasksCurrent=2\n");
        care = MirrorCare.mirrorCare(argv -> slice(0, shown.get()).run(argv), "1000", failures, clock);
        care.cleared(mirror, Option.some(directory.resolve("ws/t-23")));
        shown.set(EMPTY_SLICE);
        care.cleared(mirror, Option.some(directory.resolve("ws/t-24")));
        shown.set("ActiveState=active\nTasksCurrent=2\n");

        care.cleared(mirror, Option.some(directory.resolve("ws/t-25")));

        assertThat(failures.listed()).isEmpty();
    }

    @Test
    void aMirrorThatIsNotOnTheHost_hasNothingToClear_andEachTicketKeepsItsOwnCause() {
        var absent = mirror.resolveSibling("absent.git");

        var first = prepareAt(absent, care, directory.resolve("ws/t-26"));
        var second = prepareAt(absent, care, directory.resolve("ws/t-27"));

        assertThat(List.of(cause(first).message(), cause(second).message())).allSatisfy(message -> assertThat(message).contains("store the bundle",
                                                                                                                                "absent.git"));
        assertThat(care.cleared(absent, Option.none()).isSuccess()).isTrue();
        assertThat(failures.listed()).as("no killed git, no damaged mirror: nothing to drain the host for").isEmpty();
    }

    @Test
    void aMirrorThatCannotBeRead_isNotTakenForAbsent() throws Exception {
        var loop = mirror.resolveSibling("loop");
        var unreadable = Files.createSymbolicLink(loop, loop).resolve("app.git");

        var cleared = care.cleared(unreadable, Option.none());

        assertThat(cleared.isFailure()).as("only the host's own \"no such file\" is absent").isTrue();
    }

    @Test
    void aLinkThatPointsNowhere_isNotTakenForAbsent() throws Exception {
        var dangling = Files.createSymbolicLink(mirror.resolveSibling("dangling.git"), mirror.resolveSibling("nowhere.git"));

        var cleared = care.cleared(dangling, Option.none());

        assertThat(cleared.isFailure()).as("a link is there, so the mirror is not absent").isTrue();
    }

    @Test
    void aMirrorThatIsASymbolicLink_isClearedWhereItPoints() throws Exception {
        var real = mirror.resolveSibling("real.git");
        Files.move(mirror, real);
        Files.createSymbolicLink(mirror, real);
        var lock = plant(real.resolve("HEAD.lock"));

        var cleared = care.cleared(mirror, Option.none());

        assertThat(cleared.isSuccess()).isTrue();
        assertThat(lock).doesNotExist();
    }

    @Test
    void theClearingOfAnInterruptedPreparation_isMadeInFull_andTheInterruptStays() throws Exception {
        var lock = plant(mirror.resolve("HEAD.lock"));
        care = MirrorCare.mirrorCare(argv -> Thread.currentThread().isInterrupted()
                                             ? HostError.NotRun.notRun("systemctl", "interrupted").result()
                                             : slice(0, EMPTY_SLICE).run(argv),
                                     "1000",
                                     failures,
                                     clock);
        Thread.currentThread().interrupt();

        var cleared = care.cleared(mirror, Option.none());

        assertThat(Thread.interrupted()).isTrue();
        assertThat(cleared.isSuccess()).isTrue();
        assertThat(lock).doesNotExist();
    }

    @Test
    void theClearing_doesNotRunWhileAnotherGitHoldsTheMirror() throws Exception {
        var lock = plant(mirror.resolve("HEAD.lock"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        CommandRunner held = argv -> {
            if (argv.contains("bundle")) {
                entered.countDown();
                await(release);
            }
            return real().run(argv);
        };
        var preparing = new Thread(() -> prepare(held, directory.resolve("ws/t-6")));
        preparing.start();
        assertThat(entered.await(30, TimeUnit.SECONDS)).isTrue();
        var clearing = new Thread(() -> care.cleared(mirror, Option.none()));
        clearing.start();

        clearing.join(Duration.ofMillis(500));
        var waiting = clearing.isAlive();
        var seen = List.copyOf(hostCommands);
        var lockStands = Files.exists(lock);
        release.countDown();
        clearing.join();
        preparing.join();

        assertThat(waiting).isTrue();
        assertThat(seen).isEmpty();
        assertThat(lockStands).isTrue();
    }

    @Test
    void aMirrorThatLostATree_isRepairedByARefetch_andThePreparationSucceeds() throws Exception {
        remove(git(mirror, "rev-parse", base + "^{tree}"));
        care.cleared(mirror, Option.none());

        var made = SourceWorkspace.sourceWorkspace(fetch(), real(), mirror, care, REPO).fromSha(base, directory.resolve("ws/t-7"));

        assertThat(made.isSuccess()).isTrue();
        assertThat(gitCommands).anyMatch(argv -> argv.contains("--refetch"));
        assertThat(failures.listed()).isEmpty();
    }

    @Test
    void aClearedMirrorWhoseRefLostItsCommit_isRepairedBeforeTheBundleIsRead() throws Exception {
        remove(base);
        care.cleared(mirror, Option.none());

        var made = prepare(real(), directory.resolve("ws/t-26"));

        assertThat(made.isSuccess()).isTrue();
        assertThat(called("--refetch")).isLessThan(called("bundle"));
    }

    @Test
    void aClearedMirrorWithARefThatCannotBeRepaired_isNotMade_andTheBundleIsNeverBlamed() throws Exception {
        Files.writeString(mirror.resolve("refs/heads/gone"), "1".repeat(40) + "\n");
        care.cleared(mirror, Option.none());

        var refused = prepare(real(), directory.resolve("ws/t-27"));

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(cause(refused).message()).contains("damaged");
        assertThat(gitCommands).noneMatch(argv -> argv.contains("bundle"));
        assertThat(failures.listed()).singleElement(STRING).contains("damaged and could not be repaired");
    }

    @Test
    void aMirrorThatOriginCannotRepair_isNotMade_andItsRepositoryIsNotNamed() throws Exception {
        var only = commit("c.txt", "only here\n");
        git(work, "push", "-q", mirror.toString(), only + ":refs/heads/only");
        git(work, "reset", "-q", "--hard", base);
        remove(git(mirror, "rev-parse", only + "^{tree}"));
        care.cleared(mirror, Option.none());

        var refused = SourceWorkspace.sourceWorkspace(fetch(), real(), mirror, care, REPO).fromSha(only, directory.resolve("ws/t-8"));

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(failures.listed()).containsExactly("the mirror of acme/app on this host is damaged and could not be repaired: tell the temper lead;"
                                                      + " this host takes no job of acme/app but one every 30 minutes, which tries the repair again");
        assertThat(care.usable(REPO)).as("the poll does not name it").isFalse();
        assertThat(care.usable("acme/other")).as("the host's other mirror").isTrue();
        assertThat(PrepareExits.exitOf(cause(refused))).isEqualTo(Exit.Lost.lost(LostReason.START_FAILED));
        git(work, "branch", "found", only);
        assertThat(SourceWorkspace.sourceWorkspace(fetch(), real(), mirror, care, REPO)
                                  .fromSha(only, directory.resolve("ws/t-8"))
                                  .isSuccess()).isTrue();
        assertThat(failures.listed()).as("a proven mirror ends its alarm").isEmpty();
        assertThat(care.usable(REPO)).as("a proven mirror is named again at once").isTrue();
    }

    @Test
    void aDamagedMirror_isNamedAgainAfterHalfAnHour_andItsAlarmStays() {
        care.damaged(REPO);

        clock.advance(Duration.ofMinutes(30).minusSeconds(1));
        assertThat(care.usable(REPO)).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(care.usable(REPO)).isTrue();
        assertThat(failures.listed()).singleElement(STRING).contains("damaged");

        care.damaged(REPO);
        assertThat(care.usable(REPO)).as("found damaged again").isFalse();
    }

    @Test
    void aKilledFetchForTheBase_isNotMade_andCleared_neverBaseMissing() throws Exception {
        var behind = directory.resolve("behind.git");
        git(directory, "init", "-q", "--bare", behind.toString());
        git(behind, "remote", "add", "origin", work.toString());
        quiet(behind);

        var refused = SourceWorkspace.sourceWorkspace(fetch(), killing("origin"), behind, care, REPO)
                                     .prepare(sha256(bundle), head, directory.resolve("ws/t-9"));

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(cause(refused).message()).contains("exceeded the deadline");
        assertThat(hostCommands).isNotEmpty();
    }

    /// temper#589: the cleanup is due again at every fetch until it is made, so a mirror that outgrew the limit would fail every preparation of the host.
    @Test
    void aFetchKilledForItsMemory_isRepeatedOnceWithoutTheCleanup_andThePreparationGoesOn_withAnAlarmUntilAFetchIsWhole() throws Exception {
        var made = prepare(outOfMemory(argv -> argv.contains("fetch") && !argv.contains("--no-auto-gc")), directory.resolve("ws/t-10"));

        assertThat(made.isSuccess()).as(String.valueOf(made)).isTrue();
        assertThat(fetches()).hasSize(2).last().asInstanceOf(LIST).contains("--no-auto-gc");
        assertThat(failures.listed()).singleElement(STRING)
                                     .contains("acme/app", "git fetch ran out of its memory limit of 1024 MiB", "tell the temper lead");
        assertThat(prepare(real(), directory.resolve("ws/t-11")).isSuccess()).isTrue();
        assertThat(failures.listed()).as("a whole fetch ends the alarm").isEmpty();
        assertThat(leftBundles()).isEmpty();
    }

    @Test
    void aFetchKilledAgainWithoutTheCleanup_isNotMade_andNotRepeatedAgain() throws Exception {
        var refused = prepare(outOfMemory(argv -> argv.contains("fetch")), directory.resolve("ws/t-12"));

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(fetches()).hasSize(2);
        assertThat(failures.listed()).singleElement(STRING).contains("acme/app");
        assertThat(leftBundles()).isEmpty();
    }

    @Test
    void aKilledFetchWhoseClearingIsRefused_isNotRepeated() throws Exception {
        care = MirrorCare.mirrorCare(slice(0, "ActiveState=active\nTasksCurrent=3\n"), "1000", failures, clock);

        var refused = prepare(outOfMemory(argv -> argv.contains("fetch")), directory.resolve("ws/t-13"));

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(cause(refused).message()).as("the refusal of the clearing").contains("not empty: active, tasks 3");
        assertThat(fetches()).hasSize(1);
    }

    private List<List<String>> fetches() {
        return gitCommands.stream().filter(argv -> argv.contains("fetch")).toList();
    }

    private List<Path> packs() throws IOException {
        try (var files = Files.list(mirror.resolve("objects/pack"))) {
            return files.filter(file -> file.getFileName().toString().startsWith("pack-")).toList();
        }
    }

    private List<Path> leftBundles() throws IOException {
        try (var files = Files.list(mirror)) {
            return files.filter(file -> file.getFileName().toString().startsWith("bundle-")).toList();
        }
    }

    /// Real git behind the production runner; a call that `killed` accepts does its work and then ends as the memory limit ends it, which is how a cleanup is killed after the fetch.
    private CommandRunner outOfMemory(Predicate<List<String>> killed) {
        SeenEnvironment scope = (argv, _) -> {
            var git = argv.subList(argv.indexOf("git"), argv.size());

            return real().run(git)
                         .map(output -> CommandOutput.commandOutput(killed.test(git) ? 137 : output.exit(),
                                                                    "temper-git-entered\n" + output.output()));
        };

        return ScopedGit.scopedGit(scope, 512L * 1024 * 1024, "1000");
    }

    private void assertNothingRemoved(CommandRunner host) throws Exception {
        var lock = plant(mirror.resolve("HEAD.lock"));

        var refused = MirrorCare.mirrorCare(host, "1000", failures, clock).cleared(mirror, Option.none());

        assertThat(cause(refused)).isInstanceOf(SourceError.NotMade.class);
        assertThat(lock).exists();
    }

    /// The place of the first git call that holds `word`.
    private int called(String word) {
        return gitCommands.stream().takeWhile(argv -> !argv.contains(word)).toList().size();
    }

    private Path halfWorktree(String name) throws Exception {
        var workspace = directory.resolve("ws/" + name);
        git(mirror, "worktree", "add", "-q", "--detach", workspace.toString(), base);
        Files.writeString(mirror.resolve("worktrees/" + name + "/locked"), "initializing");
        return workspace;
    }

    private void remove(String object) throws IOException {
        var id = object.strip();
        Files.delete(mirror.resolve("objects/" + id.substring(0, 2) + "/" + id.substring(2)));
    }

    /// As `JobSources` makes a workspace: what an earlier try left there is discarded first.
    private Result<?> discardedThenPrepared(Path workspace) {
        SourceWorkspace.sourceWorkspace(fetch(), real(), mirror, care, REPO).discarded(workspace);
        return prepare(real(), workspace);
    }

    private Result<?> prepare(CommandRunner runner, Path workspace) {
        return SourceWorkspace.sourceWorkspace(fetch(), runner, mirror, care, REPO).prepare(sha256(bundle), head, workspace);
    }

    private Result<?> prepareAt(Path place, MirrorCare used, Path workspace) {
        return SourceWorkspace.sourceWorkspace(fetch(), real(), place, used, REPO).prepare(sha256(bundle), head, workspace);
    }

    private SourceFetch fetch() {
        return _ -> Result.success(bundle);
    }

    private CommandRunner real() {
        var runner = HostAdapters.boundedRunner(Duration.ofMinutes(1));
        return argv -> {
            gitCommands.add(argv);
            return runner.run(argv);
        };
    }

    /// The first call that holds `word` ends at the runner's deadline instead of running.
    private CommandRunner killing(String word) {
        var pending = new ArrayList<>(List.of(word));
        return argv -> argv.contains(word) && pending.remove(word)
                       ? HostError.NotRun.notRun(argv.getFirst(), "exceeded the deadline of PT1S").result()
                       : real().run(argv);
    }

    private CommandRunner slice(int exit, String shown) {
        return argv -> {
            hostCommands.add(argv);
            return Result.success(CommandOutput.commandOutput(exit, argv.contains("show") ? shown : ""));
        };
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Path plant(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "");
    }

    private String commit(String name, String content) throws Exception {
        Files.writeString(work.resolve(name), content);
        git(work, "add", name);
        git(work, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "commit", "-q", "-m", name);
        return git(work, "rev-parse", "HEAD").strip();
    }

    /// The product's own git runs in these mirrors without the fixture's `-c` flags: a detached maintenance of its fetch would outlive the test and write below `directory` while JUnit deletes it (#288, ticket egrmpfscy90n).
    private static void quiet(Path repository) throws Exception {
        git(repository, "config", "gc.auto", "0");
        git(repository, "config", "maintenance.auto", "false");
        git(repository, "config", "gc.autoDetach", "false");
    }

    private static String git(Path in, String... arguments) throws Exception {
        var argv = Stream.concat(Stream.of("git", "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"),
                                 Arrays.stream(arguments))
                         .toList();
        var builder = new ProcessBuilder(argv).directory(in.toFile()).redirectErrorStream(true);
        builder.environment().keySet().removeIf(key -> key.startsWith("GIT_"));
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        return output;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cause cause(Result<?> result) {
        return result.fold(cause -> cause, value -> {
            throw new AssertionError("success: " + value);
        });
    }
}

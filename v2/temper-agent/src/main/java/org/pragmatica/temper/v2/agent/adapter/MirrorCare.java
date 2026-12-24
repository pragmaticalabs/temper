package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.Environment;
import org.pragmatica.temper.v2.agent.seam.UnitProperties;
import org.pragmatica.temper.v2.agent.source.SourceError;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// The care of this host's mirrors (temper#567 2b): one exclusion per mirror, taken by every git step of the preparation and by the
/// clearing; the clearing of what a killed git left; the marks that make the next preparation prove the mirror, and the alarm of a
/// mirror that cannot be repaired. One instance per agent.
///
/// The clearing ([#cleared]) removes a lock only when both hold: this process runs no git on the mirror (the exclusion) and
/// `temper-git.slice`, stopped, reads as empty (git of an older agent may have left its maintenance running). Never the age of a file. A clearing
/// that is refused, whatever the step, stays owed. A mirror that is not on this host has nothing to clear and nothing to prove; a link that
/// points nowhere is still refused.
///
/// MARKED GUESSES: the slice is shared by every mirror, so stopping it ends git of other mirrors too; all preparations run on one thread,
/// and a caller on another thread (temper#568) calls before preparations begin. A stopped slice reads `ActiveState=inactive` and
/// `TasksCurrent=[not set]` or `0`; `stop` is bounded by the deadline of the host runner. The admin entry of a ticket's worktree is named as
/// its workspace directory is.
public final class MirrorCare {
    private static final String SLICE = "temper-git.slice";
    private static final String CLEARING = "mirror clearing";
    /// How long a mirror found damaged is not listed (#565). Only a preparation proves a mirror, and an unlisted one gets none, so it is listed again after
    /// this time: one job tries the repair again, and the alarm stays until one succeeds. MARKED GUESS: 30 minutes, long enough that a broken host fails
    /// two jobs an hour and not a queue, short enough that a repair which failed for want of the network does not close the host for a day.
    static final Duration UNLISTED = Duration.ofMinutes(30);

    /// What the git steps of a preparation and the maintenance a fetch starts can leave (git 2.43, tried on a host: a left `packed-refs.new`,
    /// `packed-refs.lock`, `gc.pid.lock`, `commit-graph.lock` or `multi-pack-index.lock` makes the next writer of that file fail). `packed-refs.new`
    /// and `gc.pid` do not end in `.lock`.
    private static final Set<Path> LOCKS = Set.of(Path.of("HEAD.lock"),
                                                  Path.of("packed-refs.lock"),
                                                  Path.of("packed-refs.new"),
                                                  Path.of("shallow.lock"),
                                                  Path.of("gc.pid"),
                                                  Path.of("gc.pid.lock"),
                                                  Path.of("gc.log.lock"),
                                                  Path.of("objects", "maintenance.lock"),
                                                  Path.of("objects", "info", "commit-graph.lock"),
                                                  Path.of("objects", "info", "commit-graphs", "commit-graph-chain.lock"),
                                                  Path.of("objects", "pack", "multi-pack-index.lock"));

    private static final Path PACKS = Path.of("objects", "pack");

    /// What git was writing in `objects/pack` when it was killed, by the prefix git gives it. Git 2.43 (tried on a host) removes a `tmp_*` only once it is
    /// two weeks old, and a `.tmp-<pid>-pack-*` never. A finished pack is `pack-<hash>.<kind>`. With the slice empty nobody writes one of these.
    private static final Set<String> HALF_WRITTEN = Set.of("tmp_pack_",
                                                           "tmp_idx_",
                                                           "tmp_rev_",
                                                           "tmp_mtimes_",
                                                           "tmp_bitmap_");

    /// The `systemctl` calls on the slice.
    private record Slice(CommandRunner host, String uid) {
        Result<Unit> emptied() {
            return called("stop", "stop", SLICE).flatMap(_ -> called("read",
                                                                     "show",
                                                                     SLICE,
                                                                     "--property=ActiveState",
                                                                     "--property=TasksCurrent"))
                         .flatMap(output -> UnitProperties.unitProperties(output.output()))
                         .flatMap(shown -> Result.all(shown.text("ActiveState"),
                                                      shown.text("TasksCurrent"))
                                                 .flatMap(Slice::empty))
                         .mapError(cause -> SourceError.NotMade.notMade(CLEARING,
                                                                        cause.message()));
        }

        private Result<CommandOutput> called(String step, String... arguments) {
            var argv = Stream.concat(Stream.of("systemctl", "--user"), Stream.of(arguments)).toList();

            return host.run(argv,
                            Environment.added(Map.of("XDG_RUNTIME_DIR", "/run/user/" + uid)))
                       .flatMap(output -> answered(step, output));
        }

        private static Result<CommandOutput> answered(String step, CommandOutput output) {
            return output.exit() == 0
                   ? success(output)
                   : SourceError.NotMade.notMade(step + " " + SLICE,
                                                 output.output())
                                        .result();
        }

        private static Result<Unit> empty(String state, String tasks) {
            return "inactive".equals(state) && Set.of("0", "[not set]").contains(tasks)
                   ? success(unit())
                   : SourceError.NotMade.notMade(SLICE, "not empty: " + state + ", tasks " + tasks).result();
        }
    }

    private static final class Mirror {
        private final ReentrantLock lock = new ReentrantLock();
        /// The workspaces whose clearing was refused since the last one that was made; under the exclusion.
        private final Set<Option<Path>> refused = new HashSet<>();
        /// A kill that no complete clearing has followed yet.
        private volatile boolean uncleared;
        /// The name of the bundle a preparation has in the mirror now: in use, so no clearing takes it for a left one.
        private volatile Option<String> bundle = Option.none();
        /// Cleared since the last proof.
        private volatile boolean unproven;
    }

    private final Option<Slice> slice;
    private final Option<Failures> failures;
    private final Clock clock;
    private final Map<Path, Mirror> mirrors = new ConcurrentHashMap<>();
    /// The repositories whose mirror was found damaged, with the time of it, until a preparation proves the mirror.
    private final Map<String, Instant> damaged = new ConcurrentHashMap<>();

    private MirrorCare(Option<Slice> slice, Option<Failures> failures, Clock clock) {
        this.slice = slice;
        this.failures = failures;
        this.clock = clock;
    }

    /// Exclusion only: nothing is cleared (git that runs in no slice, which only a test does).
    public static MirrorCare untouched() {
        return new MirrorCare(Option.none(), Option.none(), HostClock.system());
    }

    public static MirrorCare mirrorCare(CommandRunner host, String uid, Failures failures, Clock clock) {
        return new MirrorCare(Option.some(new Slice(host, uid)), Option.some(failures), clock);
    }

    /// The clearing of `mirror`, with the locks of the worktree of the ticket whose workspace `worktree` is (none: at agent start, temper#568).
    /// Holds the mirror's exclusion; a slice not proven empty removes nothing.
    public Result<Unit> cleared(Path mirror, Option<Path> worktree) {
        return slice.map(known -> excluded(mirror,
                                           () -> uninterrupted(() -> clearing(known, mirror, worktree))))
                    .or(() -> success(unit()));
    }

    <T> T excluded(Path mirror, Supplier<T> step) {
        var lock = state(mirror).lock;

        lock.lock();
        try {
            return step.get();
        } finally {
            lock.unlock();
        }
    }

    /// The clearing a kill left owing, before the next git step on the mirror.
    Result<Unit> settled(Path mirror, Option<Path> worktree) {
        return state(mirror).uncleared
               ? cleared(mirror, worktree)
               : success(unit());
    }

    /// The preparation's own bundle, which outlives a clearing in the middle of it (temper#589), until [#released].
    Unit inUse(Path mirror, Path bundle) {
        state(mirror).bundle = Option.some(bundle.getFileName().toString());

        return unit();
    }

    Unit released(Path mirror) {
        state(mirror).bundle = Option.none();

        return unit();
    }

    /// The mirror's cleanup needs more memory than a fetch may use (temper#589): listed until a fetch with its cleanup is whole.
    Unit outgrown(String repo, Cause cause) {
        return failures.map(known -> known.recordHost(outgrownStep(repo),
                                                      "mirror of " + repo
                                                     + ": " + cause.message()
                                                     + "; it is repeated without git's cleanup: tell the temper lead to repack it"))
                       .or(unit());
    }

    Unit fetched(String repo) {
        return failures.map(known -> known.clear(outgrownStep(repo)))
                       .or(unit());
    }

    private static String outgrownStep(String repo) {
        return "mirror memory " + repo;
    }

    boolean unproven(Path mirror) {
        return state(mirror).unproven;
    }

    Unit proved(Path mirror, String repo) {
        state(mirror).unproven = false;
        damaged.remove(repo);

        return failures.map(known -> known.clear(alarmStep(repo)))
                       .or(unit());
    }

    public Unit damaged(String repo) {
        damaged.put(repo, clock.instant());

        return failures.map(known -> known.recordHost(alarmStep(repo),
                                                      alarm(repo)))
                       .or(unit());
    }

    /// Whether a job of `repo` may come to this host: its mirror was not found damaged within the last `UNLISTED`.
    public boolean usable(String repo) {
        return Option.option(damaged.get(repo))
                     .filter(found -> clock.instant()
                                           .isBefore(found.plus(UNLISTED)))
                     .isEmpty();
    }

    private static String alarmStep(String repo) {
        return "mirror " + repo;
    }

    private static String alarm(String repo) {
        return "the mirror of " + repo
             + " on this host is damaged and could not be repaired: tell the temper lead; this host takes no job of " + repo
             + " but one every " + UNLISTED.toMinutes()
             + " minutes, which tries the repair again";
    }

    private Mirror state(Path mirror) {
        return mirrors.computeIfAbsent(mirror.toAbsolutePath().normalize(),
                                       _ -> new Mirror());
    }

    private Result<Unit> clearing(Slice known, Path mirror, Option<Path> worktree) {
        var state = state(mirror);

        if (isAbsent(mirror)) {
            return made(state, mirror);
        }

        state.uncleared = true;

        return known.emptied()
                    .flatMap(_ -> swept(state, mirror, worktree))
                    .fold(cause -> refused(state, mirror, worktree, cause),
                          _ -> made(state, mirror));
    }

    /// Only the host's own "no such file" is absent: a mirror that cannot be read, and a link that points nowhere, are not.
    private static boolean isAbsent(Path mirror) {
        return ! HostAdapters.presence(mirror,
                                       mirror.toString(),
                                       LinkOption.NOFOLLOW_LINKS)
                             .or(true);
    }

    private Result<Unit> made(Mirror state, Path mirror) {
        state.uncleared = false;
        state.refused.clear();
        failures.map(known -> known.clear(clearingStep(mirror)));

        return success(unit());
    }

    /// The clearing stays owed, so no git runs on the mirror and every ticket for it ends as not made, to be booked again. Refused for a second
    /// ticket in a row, it is the host's alarm; one ticket asks several times within a second and may meet a slice that is still ending.
    private Result<Unit> refused(Mirror state, Path mirror, Option<Path> worktree, Cause cause) {
        state.refused.add(worktree);
        if (state.refused.size() > 1) {
            failures.map(known -> known.recordHost(clearingStep(mirror), refusedAlarm(mirror, cause)));
        }

        return cause.result();
    }

    private static String clearingStep(Path mirror) {
        return CLEARING + " " + mirror;
    }

    private static String refusedAlarm(Path mirror, Cause cause) {
        return "mirror " + shortened(mirror)
             + " cannot be cleared: drain this host now and tell the temper lead: " + cause.message();
    }

    /// The owner and the name: an alarm is cut at [Failures#WIDTH] characters, and its cause stands last.
    static String shortened(Path mirror) {
        return mirror.getParent()
                     .getFileName() + "/" + mirror.getFileName();
    }

    private static Result<Unit> swept(Mirror state, Path mirror, Option<Path> worktree) {
        state.unproven = true;
        var own = worktree.map(path -> Path.of("worktrees").resolve(path.getFileName()));

        return resolved(mirror).flatMap(root -> locks(root, own).map(found -> unused(state, found))
                                                     .flatMap(found -> removed(root, found, own)));
    }

    private static List<Path> unused(Mirror state, List<Path> found) {
        return found.stream()
                    .filter(file -> !state.bundle.map(name -> file.equals(Path.of(name)))
                                                 .or(false))
                    .toList();
    }

    /// The directory itself: a walk does not enter a root that is a symbolic link, and would find nothing there.
    private static Result<Path> resolved(Path mirror) {
        return Result.lift(cause -> SourceError.NotMade.notMade(CLEARING, cause.toString()),
                           () -> mirror.toRealPath());
    }

    private static Result<Unit> removed(Path mirror, List<Path> found, Option<Path> own) {
        var named = found.stream().collect(Collectors.partitioningBy(file -> named(file, own)));

        return Result.allOf(named.get(true).stream().map(file -> gone(mirror.resolve(file))).toList())
                     .mapToUnit()
                     .mapError(cause -> SourceError.NotMade.notMade(CLEARING,
                                                                    cause.message()))
                     .flatMap(_ -> noUnknown(named.get(false)));
    }

    private static Result<Unit> noUnknown(List<Path> unknown) {
        return unknown.isEmpty()
               ? success(unit())
               : SourceError.NotMade.notMade(CLEARING, "unknown lock " + unknown).result();
    }

    private static boolean named(Path file, Option<Path> own) {
        var name = file.getFileName().toString();

        return LOCKS.contains(file) || halfWritten(file) || file.startsWith("refs") || own.map(file::startsWith)
                                                                                          .or(false) || file.getNameCount() == 1
                                                                                                        && name.startsWith("bundle-")
                                                                                                        && name.endsWith(".bundle");
    }

    /// The lock files, half-written packs and left bundles of the mirror, relative to it; the worktrees of other tickets are not entered.
    private static Result<List<Path>> locks(Path mirror, Option<Path> own) {
        var found = new ArrayList<Path>();
        var visitor = new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                return anothers(mirror.relativize(directory), own)
                       ? FileVisitResult.SKIP_SUBTREE
                       : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (leftover(mirror.relativize(file))) {
                    found.add(mirror.relativize(file));
                }

                return FileVisitResult.CONTINUE;
            }
        };

        return Result.lift(cause -> SourceError.NotMade.notMade(CLEARING,
                                                                cause.toString()),
                           () -> Files.walkFileTree(mirror, visitor))
                     .map(_ -> List.copyOf(found));
    }

    private static boolean anothers(Path directory, Option<Path> own) {
        return directory.getNameCount() == 2
               && directory.startsWith("worktrees")
               && !own.map(directory::equals)
                      .or(false);
    }

    private static boolean leftover(Path file) {
        var name = file.getFileName().toString();

        return LOCKS.contains(file) || halfWritten(file) || name.endsWith(".lock") || name.startsWith("bundle-") && name.endsWith(".bundle");
    }

    private static boolean halfWritten(Path file) {
        var name = file.getFileName().toString();

        return PACKS.equals(file.getParent())
               && (HALF_WRITTEN.stream().anyMatch(name::startsWith) || name.startsWith(".tmp-") && name.contains("-pack-"));
    }

    /// A directory and everything under it; one that is not there is already gone.
    static Result<Unit> deleted(Path directory) {
        return Result.lift(cause -> SourceError.NotMade.notMade("worktree",
                                                                cause.toString()),
                           () -> Files.walk(directory))
                     .flatMap(MirrorCare::deletedAll)
                     .fold(cause -> gone(directory),
                           _ -> success(unit()));
    }

    private static Result<Unit> deletedAll(Stream<Path> walked) {
        try (walked) {
            return Result.allOf(walked.sorted(Comparator.reverseOrder()).map(MirrorCare::gone).toList()).mapToUnit();
        }
    }

    private static Result<Unit> gone(Path file) {
        return Result.lift(cause -> SourceError.NotMade.notMade(CLEARING,
                                                                cause.toString()),
                           () -> Files.deleteIfExists(file))
                     .mapToUnit();
    }

    /// The clearing of a cancelled preparation runs on the thread that was interrupted: the interrupt waits until it is done.
    private static <T> T uninterrupted(Supplier<T> work) {
        var interrupted = Thread.interrupted();

        try {
            return work.get();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}

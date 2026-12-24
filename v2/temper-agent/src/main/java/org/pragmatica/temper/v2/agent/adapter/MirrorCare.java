package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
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
/// `temper-git.slice`, stopped, reads as empty (a fetch's detached maintenance is outside the exclusion). Never the age of a file. A clearing
/// that is refused, whatever the step, stays owed.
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

        state.uncleared = true;

        return known.emptied()
                    .flatMap(_ -> swept(state, mirror, worktree))
                    .fold(cause -> refused(state, mirror, worktree, cause),
                          _ -> made(state, mirror));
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
        return "mirror " + mirror.getParent()
                                 .getFileName()
             + "/" + mirror.getFileName()
             + " cannot be cleared after a killed git: drain this host now and tell the temper lead: " + cause.message();
    }

    private static Result<Unit> swept(Mirror state, Path mirror, Option<Path> worktree) {
        state.unproven = true;
        var own = worktree.map(path -> Path.of("worktrees").resolve(path.getFileName()));

        return resolved(mirror).flatMap(root -> locks(root, own).flatMap(found -> removed(root, found, own)));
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
               : SourceError.NotMade.notMade(CLEARING, "a lock of no known kind stays in the mirror: " + unknown).result();
    }

    private static boolean named(Path file, Option<Path> own) {
        var name = file.getFileName().toString();

        return LOCKS.contains(file) || file.startsWith("refs") || own.map(file::startsWith)
                                                                     .or(false) || file.getNameCount() == 1
                                                                                   && name.startsWith("bundle-")
                                                                                   && name.endsWith(".bundle");
    }

    /// The lock files and left bundles of the mirror, relative to it; the worktrees of other tickets are not entered.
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

        return LOCKS.contains(file) || name.endsWith(".lock") || name.startsWith("bundle-") && name.endsWith(".bundle");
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

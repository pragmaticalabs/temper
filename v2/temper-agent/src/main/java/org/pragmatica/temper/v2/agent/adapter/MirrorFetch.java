package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.agent.unit.TicketAlarm;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;
import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Clones the repositories the controller lists and this host has no mirror of, so a new host needs no list of its own. One clone at a time, on
/// its own thread, never on the poll's. A clone is made in `clone/` and only then moved to `mirror/<owner>/<name>.git`: the poll reports what is
/// under `mirror/`, so the controller never hears of half a repository. A clone that fails is the host's alarm `clone` and is tried again after
/// `RETRY` [guess: 5 minutes]; the host works on with the mirrors it has. A mirror that is no longer listed stays.
/// NAMED LIMIT: the clearing of a damaged mirror stops every git of the agent (`MirrorCare`), a running clone too; that clone then fails and is tried again.
public final class MirrorFetch {
    static final Duration RETRY = Duration.ofMinutes(5);
    /// MARKED GUESS: 30 minutes, for a repository of some GiB on a slow line. The clones of the others wait that long at most, the jobs never.
    static final Duration CLONE_DEADLINE = Duration.ofMinutes(30);
    static final String STEP = "clone";
    private static final String SUFFIX = ".git";

    private final Path root;
    private final CommandRunner git;
    private final ExecutorService worker;
    private final Clock clock;
    private final Consumer<TicketAlarm> alarms;
    private final Consumer<String> clear;
    private final AtomicReference<Option<Flight>> flying = new AtomicReference<>(none());
    private final Map<String, Instant> failed = new ConcurrentHashMap<>();

    private MirrorFetch(Path root,
                        CommandRunner git,
                        ExecutorService worker,
                        Clock clock,
                        Consumer<TicketAlarm> alarms,
                        Consumer<String> clear) {
        this.root = root;
        this.git = git;
        this.worker = worker;
        this.clock = clock;
        this.alarms = alarms;
        this.clear = clear;
    }

    /// `root` is the agent's directory; `clear` ends the alarm of a step.
    public static MirrorFetch mirrorFetch(Path root,
                                          CommandRunner git,
                                          ExecutorService worker,
                                          Clock clock,
                                          Consumer<TicketAlarm> alarms,
                                          Consumer<String> clear) {
        return new MirrorFetch(root, git, worker, clock, alarms, clear);
    }

    private record Flight(Repo repo, Future<Result<Unit>> outcome) {
        static Flight flight(Repo repo, Future<Result<Unit>> outcome) {
            return new Flight(repo, outcome);
        }
    }

    record NotCloned(String repo, String message) implements Cause {
        static NotCloned notCloned(String repo, String why) {
            return new NotCloned(repo, repo + ": " + why);
        }
    }

    /// Reads the outcome of a clone that has ended, then starts the next one that is due, and returns without waiting for it.
    public Unit follow(List<Repo> listed) {
        flying.get().filter(flight -> flight.outcome()
                                            .isDone()).onPresent(this::settled);
        forget(listed);

        return flying.get()
                     .isPresent()
               ? unit()
               : listed.stream()
                       .filter(this::due)
                       .findFirst()
                       .map(this::started)
                       .orElse(unit());
    }

    /// A repository taken off the list takes its failure with it.
    private void forget(List<Repo> listed) {
        var names = listed.stream().map(MirrorFetch::key).toList();

        if (failed.keySet().retainAll(names)) {
            clearWhenNoneFailed();
        }
    }

    private void clearWhenNoneFailed() {
        if (failed.isEmpty()) {
            clear.accept(STEP);
        }
    }

    private boolean due(Repo repo) {
        return ! waits(repo) && !held(repo);
    }

    private boolean waits(Repo repo) {
        return Option.option(failed.get(key(repo)))
                     .filter(at -> clock.instant()
                                        .isBefore(at.plus(RETRY)))
                     .isPresent();
    }

    /// GitHub does not tell `Acme/Tool` from `acme/tool`, so neither does this.
    private boolean held(Repo repo) {
        var mirror = Path.of(key(repo) + SUFFIX);

        return named(root.resolve("mirror"),
                     mirror.getParent().toString()).stream()
                    .flatMap(owner -> named(owner,
                                            mirror.getFileName().toString()).stream())
                    .findAny()
                    .isPresent();
    }

    /// What `directory` holds under that name in any case; a directory that is not there holds nothing.
    private static List<Path> named(Path directory, String name) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Stream<Path>>)() -> Files.list(directory))
                     .map(entries -> namedIn(entries, name))
                     .or(List.of());
    }

    private static List<Path> namedIn(Stream<Path> listed, String name) {
        try (var entries = listed) {
            return entries.filter(entry -> entry.getFileName()
                                                .toString()
                                                .equalsIgnoreCase(name))
                          .toList();
        }
    }

    private static String key(Repo repo) {
        return repo.name()
                   .toLowerCase(Locale.ROOT);
    }

    private Unit started(Repo repo) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Future<Result<Unit>>>)() -> worker.submit(() -> cloned(repo)))
                     .fold(cause -> failed(repo, cause),
                           outcome -> flies(repo, outcome));
    }

    private Unit flies(Repo repo, Future<Result<Unit>> outcome) {
        flying.set(some(Flight.flight(repo, outcome)));

        return unit();
    }

    private void settled(Flight flight) {
        flying.set(none());
        Result.lift(Causes::fromThrowable,
                    (ThrowingFn0<Result<Unit>>) flight.outcome()::get)
              .flatMap(result -> result)
              .fold(cause -> failed(flight.repo(),
                                    cause),
                    _ -> made(flight.repo()));
    }

    private Unit failed(Repo repo, Cause cause) {
        failed.put(key(repo), clock.instant());
        alarms.accept(TicketAlarm.ticketAlarm(STEP,
                                              none(),
                                              NotCloned.notCloned(repo.name(), cause.message())));

        return unit();
    }

    private Unit made(Repo repo) {
        failed.remove(key(repo));
        clearWhenNoneFailed();

        return unit();
    }

    /// On the worker. The name and the address are judged again here: they become a path and an argument of git. What an earlier attempt left is
    /// deleted first.
    private Result<Unit> cloned(Repo listed) {
        var work = root.resolve("clone");
        var made = work.resolve("made" + SUFFIX);

        return Repo.parsed(listed.name(),
                           listed.url())
                   .flatMap(repo -> MirrorCare.deleted(work)
                                              .flatMap(_ -> directory(work))
                                              .flatMap(_ -> git.run(GitCommand.gitCommand(work,
                                                                                          "clone",
                                                                                          "--quiet",
                                                                                          "--mirror",
                                                                                          "--",
                                                                                          repo.url(),
                                                                                          made.toString()),
                                                                    GitCommand.ENVIRONMENT))
                                              .flatMap(output -> ended(output))
                                              .flatMap(_ -> placed(made,
                                                                   root.resolve("mirror").resolve(repo.name() + SUFFIX))));
    }

    private static Result<Unit> ended(CommandOutput output) {
        return output.exit() == 0
               ? success(unit())
               : Causes.cause("git exit " + output.exit() + ": " + HostText.lastLine(output.output())).result();
    }

    private static Result<Unit> placed(Path made, Path mirror) {
        return directory(mirror.getParent()).flatMap(_ -> Result.lift(Causes::fromThrowable,
                                                                      (ThrowingFn0<Path>)() -> Files.move(made,
                                                                                                          mirror,
                                                                                                          StandardCopyOption.ATOMIC_MOVE)))
                        .mapToUnit();
    }

    private static Result<Unit> directory(Path path) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>)() -> Files.createDirectories(path))
                     .mapToUnit();
    }
}

package org.pragmatica.temper.testsupport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;


/// The enforcer of "a test's child processes are gone when the test ends", on every exit path. A test's own cleanup can miss
/// a child (a bare `destroy` of the `flock` whose `sh` child then runs on, re-parented to init) or never run (an assertion
/// failing first). `reap` runs after the test and kills what is left of this JVM's children: its live descendants, and on
/// Linux every process whose environment carries `HermeticProcess.OWNER` (an orphan is no descendant any more, but the mark
/// survives the re-parenting). Descendants are killed with the root, repeatedly, so a shell that forks while it dies is caught.
///
/// **Platform limit (macOS).** The mark is read from `/proc/<pid>/environ`, which only Linux has. Elsewhere `reap` sees live
/// descendants only: a child whose parent died first (re-parented to init) is invisible and survives. The tests that depend on
/// finding such an orphan are named `..._onLinux` and skip elsewhere. Children are not put in a process group of their own
/// (Java cannot `setpgid`; a `setsid`/`perl` wrapper in front of every child would change the argv the tests assert on), and
/// every temper build runs on a Linux host, so the limit is stated, not engineered away.
///
/// **Scope.** `reap(keep)` spares the pids in `keep`: the extension passes the processes that already existed when the test (or
/// class) began, so a class-scoped fixture started in `@BeforeAll` survives the tests of its class and goes at `afterAll`.
/// Pids are not reused within a test in practice; a reused pid of a spared process would be spared too (harmless).
public final class ChildReaper {
    private static final int ROUNDS = 10;
    private static final long GONE_SECONDS = 10;
    private static final byte[] MARK = (HermeticProcess.OWNER_VARIABLE + "=" + HermeticProcess.OWNER + "\0").getBytes(StandardCharsets.UTF_8);

    private ChildReaper() {}

    /// Kills every process this JVM's tests left behind; returns one line per process killed (pid and command line), empty when none.
    public static List<String> reap() {
        return reap(Set.of());
    }

    /// As [#reap()], sparing the processes whose pids are in `keep` (those that existed before the test or class began).
    public static List<String> reap(Set<Long> keep) {
        var killed = new LinkedHashMap<Long, String>();

        for (var round = 0; round < ROUNDS; round++) {
            var victims = victims().stream().filter(handle -> !keep.contains(handle.pid())).toList();

            if (victims.isEmpty()) {
                break;
            }
            victims.forEach(handle -> killed.putIfAbsent(handle.pid(), describe(handle)));
            victims.forEach(ChildReaper::kill);
        }

        return new ArrayList<>(killed.entrySet().stream().map(Map.Entry::getValue).toList());
    }

    /// The pids of everything `reap` would kill now: the baseline a test or class begins with.
    public static Set<Long> alive() {
        return victims().stream().map(ProcessHandle::pid).collect(Collectors.toUnmodifiableSet());
    }

    /// Kills `process` and everything below it, descendants first-listed so none is lost when the root dies: a bare `destroy` of
    /// `flock … sh -c '<loop>'` kills the `flock` and leaves the `sh` re-parented to init (the 7-day orphans of #114). A holder
    /// or stand-in started by a test is torn down with this, never with `destroy` / `destroyForcibly` alone.
    public static void destroyTree(Process process) {
        destroyTree(process.toHandle());
    }

    public static void destroyTree(ProcessHandle root) {
        var below = root.descendants().toList();

        below.forEach(ProcessHandle::destroyForcibly);
        root.destroyForcibly();
        below.forEach(handle -> {
            try {
                handle.onExit().get(GONE_SECONDS, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // gone or unkillable: the reaper after the test lists it
            }
        });
    }

    /// Live processes that are descendants of this JVM or marked as its tests' children, this JVM excluded.
    static List<ProcessHandle> victims() {
        var found = new LinkedHashMap<Long, ProcessHandle>();
        var self = ProcessHandle.current().pid();

        ProcessHandle.current().descendants().filter(ProcessHandle::isAlive).forEach(handle -> found.put(handle.pid(), handle));
        marked().filter(handle -> handle.pid() != self && handle.isAlive()).forEach(handle -> found.put(handle.pid(), handle));

        return new ArrayList<>(found.values());
    }

    private static java.util.stream.Stream<ProcessHandle> marked() {
        var proc = Path.of("/proc");

        if (!Files.isDirectory(proc.resolve("self"))) {
            return java.util.stream.Stream.empty();
        }
        try (var entries = Files.list(proc)) {
            return entries.map(path -> path.getFileName().toString())
                          .filter(name -> !name.isEmpty() && name.chars().allMatch(Character::isDigit))
                          .map(Long::parseLong)
                          .filter(ChildReaper::carriesMark)
                          .flatMap(pid -> ProcessHandle.of(pid).stream())
                          .toList()
                          .stream();
        } catch (IOException e) {
            return java.util.stream.Stream.empty();
        }
    }

    private static boolean carriesMark(long pid) {
        try {
            return indexOf(Files.readAllBytes(Path.of("/proc", Long.toString(pid), "environ"))) >= 0;
        } catch (IOException | RuntimeException e) {
            // gone, another user's, or a kernel thread: not ours
            return false;
        }
    }

    /// The position of `MARK` as a whole entry (the start of the block or right after a NUL), or -1.
    static int indexOf(byte[] environ) {
        outer:
        for (var from = 0; from + MARK.length <= environ.length; from++) {
            if (from > 0 && environ[from - 1] != 0) {
                continue;
            }
            for (var i = 0; i < MARK.length; i++) {
                if (environ[from + i] != MARK[i]) {
                    continue outer;
                }
            }
            return from;
        }

        return -1;
    }

    private static String describe(ProcessHandle handle) {
        return handle.pid() + " " + handle.info().commandLine().or(() -> handle.info().command()).orElse("?");
    }

    private static void kill(ProcessHandle handle) {
        handle.destroyForcibly();
        try {
            handle.onExit().get(GONE_SECONDS, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // unkillable or already gone: the next round lists it again if it is still alive
        }
    }
}

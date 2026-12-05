package org.pragmatica.temper.v2.agent.mutate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.HostError;

/// A model of the unit's cgroup subtree that refuses what the kernel refuses, and logs every attempt in order as `create <cg>` /
/// `write <cg>/<file>=<text>` / `proc <pid>/<file>=<text>`, so a test reads what was written WHERE. The unit's own cgroup `""`
/// holds the driver at first and its children (`driver`, `m-<mid>`) sit one level below it.
///
/// Modelled: a missing cgroup or file (ENOENT), a second create (EEXIST), a dead pid (ESRCH), no internal processes (a pid cannot
/// join a cgroup that enables controllers, controllers cannot be enabled in a cgroup that holds a process: EBUSY), a controller
/// the unit was not delegated or that the parent does not enable (`memory.max`, `memory.events.local` do not exist then),
/// `cgroup.kill` taking `1` and ending every member, `oom_score_adj` lowering refused, and a fork inheriting its parent's
/// cgroup. Not modelled (H6 items in the lane facts file): write permission on the subtree (Delegate=yes, uid), real limit
/// enforcement and oom accounting, kill racing a forking member, the exact errno of a mode-000 file, threaded cgroups, zombies.
final class RecordingCgroupFs implements CgroupFs {
    private static final Set<String> DELEGATED = Set.of("memory", "cpu");
    private static final String CONTROLLED = "memory.max";

    final List<String> log = new ArrayList<>();
    private final Map<String, Set<String>> controllers = new LinkedHashMap<>();
    private final Map<Long, Proc> procs = new HashMap<>();
    private final Map<String, String> files = new HashMap<>();
    private final Set<String> unreadable = new HashSet<>();
    private long nextPid = 10_000;

    RecordingCgroupFs() {
        controllers.put("", new TreeSet<>());
    }

    private static final class Proc {
        String cgroup;
        int adj;
        boolean alive = true;

        Proc(String cgroup, int adj) {
            this.cgroup = cgroup;
            this.adj = adj;
        }
    }

    RecordingCgroupFs process(long pid, String cgroup, int oomScoreAdj) {
        require(cgroup);
        procs.put(pid, new Proc(cgroup, oomScoreAdj));
        return this;
    }

    long fork(long parent) {
        var from = live(parent);
        var child = nextPid++;

        procs.put(child, new Proc(from.cgroup, from.adj));
        return child;
    }

    String cgroupOf(long pid) {
        return procs.get(pid).cgroup;
    }

    boolean alive(long pid) {
        return procs.get(pid).alive;
    }

    void exit(long pid) {
        procs.get(pid).alive = false;
    }

    RecordingCgroupFs file(String cgroup, String file, String text) {
        require(cgroup);
        files.put(path(cgroup, file), text);
        return this;
    }

    RecordingCgroupFs unreadable(String cgroup, String file) {
        unreadable.add(path(cgroup, file));
        return this;
    }

    @Override
    public Result<Unit> create(String cgroup) {
        log.add("create " + cgroup);
        return controllers.containsKey(cgroup)
               ? refused("EEXIST " + cgroup)
               : created(cgroup);
    }

    @Override
    public Result<Unit> write(String cgroup, String file, String text) {
        log.add("write " + path(cgroup, file) + "=" + text);
        return controllers.containsKey(cgroup)
               ? writeFile(cgroup, file, text)
               : refused("ENOENT " + cgroup);
    }

    @Override
    public Result<Option<String>> find(String cgroup, String file) {
        var path = path(cgroup, file);

        return unreadable.contains(path)
               ? HostError.Unreadable.unreadable(path, "permission denied").result()
               : Result.success(Option.option(exists(cgroup, file)
                                              ? files.get(path)
                                              : null));
    }

    @Override
    public Result<Unit> writeProc(long pid, String file, String text) {
        log.add("proc " + pid + "/" + file + "=" + text);
        return procs.containsKey(pid) && procs.get(pid).alive && "oom_score_adj".equals(file)
               ? adjusted(procs.get(pid), text)
               : refused("ENOENT /proc/" + pid + "/" + file);
    }

    private Result<Unit> created(String cgroup) {
        controllers.put(cgroup, new TreeSet<>());
        return Result.unitResult();
    }

    private Result<Unit> writeFile(String cgroup, String file, String text) {
        return switch (file) {
            case "cgroup.procs" -> move(cgroup, text);
            case "cgroup.subtree_control" -> subtreeControl(cgroup, text);
            case "cgroup.kill" -> kill(cgroup, text);
            case CONTROLLED -> memoryEnabled(cgroup)
                               ? Result.unitResult()
                               : refused("ENOENT " + path(cgroup, file));
            default -> refused("ENOENT " + path(cgroup, file));
        };
    }

    private Result<Unit> move(String cgroup, String text) {
        var proc = procs.get(Long.parseLong(text.strip()));

        return proc == null || !proc.alive
               ? refused("ESRCH " + text)
               : controllers.get(cgroup).isEmpty()
                 ? moved(proc, cgroup)
                 : refused("EBUSY " + cgroup + " enables controllers");
    }

    private static Result<Unit> moved(Proc proc, String cgroup) {
        proc.cgroup = cgroup;
        return Result.unitResult();
    }

    private Result<Unit> subtreeControl(String cgroup, String text) {
        var words = List.of(text.strip().split("\\s+"));
        var enabling = words.stream().anyMatch(word -> word.startsWith("+"));

        return enabling && !members(cgroup).isEmpty()
               ? refused("EBUSY " + cgroup + " holds a process")
               : words.stream().allMatch(word -> available(cgroup, word))
                 ? applied(cgroup, words)
                 : refused("ENOENT controller in " + text);
    }

    private boolean available(String cgroup, String word) {
        var name = word.substring(1);

        return (word.startsWith("-") || word.startsWith("+")) && (word.startsWith("-")
                                                                  ? controllers.get(cgroup).contains(name)
                                                                  : cgroup.isEmpty() && DELEGATED.contains(name));
    }

    private Result<Unit> applied(String cgroup, List<String> words) {
        words.forEach(word -> toggle(controllers.get(cgroup), word));
        return Result.unitResult();
    }

    private static void toggle(Set<String> enabled, String word) {
        if (word.startsWith("+")) {
            enabled.add(word.substring(1));
        } else {
            enabled.remove(word.substring(1));
        }
    }

    private Result<Unit> kill(String cgroup, String text) {
        return "1".equals(text.strip())
               ? killed(cgroup)
               : refused("EINVAL cgroup.kill takes 1");
    }

    private Result<Unit> killed(String cgroup) {
        members(cgroup).forEach(proc -> proc.alive = false);
        return Result.unitResult();
    }

    private static Result<Unit> adjusted(Proc proc, String text) {
        var wanted = Integer.parseInt(text.strip());

        return wanted < proc.adj
               ? refused("EACCES lowering oom_score_adj needs CAP_SYS_RESOURCE")
               : set(proc, wanted);
    }

    private static Result<Unit> set(Proc proc, int wanted) {
        proc.adj = wanted;
        return Result.unitResult();
    }

    private List<Proc> members(String cgroup) {
        return procs.values().stream().filter(proc -> proc.alive && proc.cgroup.equals(cgroup)).toList();
    }

    private boolean memoryEnabled(String cgroup) {
        return !cgroup.isEmpty() && controllers.get("").contains("memory");
    }

    /// `cpu.stat` is in every non-root cgroup; `memory.events.local` only where the parent enables memory; the rest only if seeded.
    private boolean exists(String cgroup, String file) {
        return controllers.containsKey(cgroup) && files.containsKey(path(cgroup, file)) && (!"memory.events.local".equals(file)
                                                                                           || memoryEnabled(cgroup));
    }

    private Proc live(long pid) {
        return procs.get(pid);
    }

    private void require(String cgroup) {
        if (!controllers.containsKey(cgroup)) {
            throw new IllegalStateException("test arrangement names a cgroup that was never created: " + cgroup);
        }
    }

    private static Result<Unit> refused(String errno) {
        return Causes.cause(errno).result();
    }

    private static String path(String cgroup, String file) {
        return cgroup.isEmpty()
               ? file
               : cgroup + "/" + file;
    }
}

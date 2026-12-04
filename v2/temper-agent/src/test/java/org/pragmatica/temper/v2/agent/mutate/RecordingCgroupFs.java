package org.pragmatica.temper.v2.agent.mutate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;

/// An in-memory cgroup subtree: every create and write is logged in order as `create <cg>` / `write <cg>/<file>=<text>` /
/// `proc <pid>/<file>=<text>`, so a test reads what was written WHERE, not only that something was.
final class RecordingCgroupFs implements CgroupFs {
    final List<String> log = new ArrayList<>();
    final Map<String, String> files = new HashMap<>();

    RecordingCgroupFs file(String cgroup, String file, String text) {
        files.put(path(cgroup, file), text);
        return this;
    }

    private static String path(String cgroup, String file) {
        return cgroup.isEmpty() ? file : cgroup + "/" + file;
    }

    @Override
    public Result<Unit> create(String cgroup) {
        log.add("create " + cgroup);
        return Result.unitResult();
    }

    @Override
    public Result<Unit> write(String cgroup, String file, String text) {
        log.add("write " + path(cgroup, file) + "=" + text);
        files.put(path(cgroup, file), text);
        return Result.unitResult();
    }

    @Override
    public Result<Option<String>> find(String cgroup, String file) {
        return Result.success(Option.option(files.get(path(cgroup, file))));
    }

    RecordingCgroupFs process(long pid, String cgroup, int oomScoreAdj) {
        return this;
    }

    long fork(long parent) {
        return 0;
    }

    String cgroupOf(long pid) {
        return "";
    }

    boolean alive(long pid) {
        return true;
    }

    void exit(long pid) {}

    RecordingCgroupFs unreadable(String cgroup, String file) {
        return this;
    }

    @Override
    public Result<Unit> writeProc(long pid, String file, String text) {
        log.add("proc " + pid + "/" + file + "=" + text);
        return Result.unitResult();
    }
}

package org.pragmatica.temper.v2.agent.mutate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;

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
    public Result<String> read(String cgroup, String file) {
        var text = files.get(path(cgroup, file));
        return text == null
               ? Causes.cause("no such file " + path(cgroup, file)).result()
               : Result.success(text);
    }

    @Override
    public Result<Unit> writeProc(long pid, String file, String text) {
        log.add("proc " + pid + "/" + file + "=" + text);
        return Result.unitResult();
    }
}

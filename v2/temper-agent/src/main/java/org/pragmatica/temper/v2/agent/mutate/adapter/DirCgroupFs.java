package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.CgroupFs;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The unit's cgroup subtree on the host: `unit` is the unit's delegated directory (`""` is it, `driver` and `m-<mid>` its children),
/// `proc` the host's process directory. Reads go through `HostFiles` rooted at the unit; writes are plain file writes (a cgroup control
/// file is written, never created or replaced).
public record DirCgroupFs(Path unit, HostFiles files, Path proc) implements CgroupFs {
    public DirCgroupFs(Path unit, HostFiles files, Path proc) {
        this.unit = unit;
        this.files = files;
        this.proc = proc;
        Components.nonNull(this);
    }

    public static DirCgroupFs dirCgroupFs(Path unit, HostFiles files, Path proc) {
        return new DirCgroupFs(unit, files, proc);
    }

    @Override
    public Result<Unit> create(String cgroup) {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.createDirectory(unit.resolve(cgroup)))
                     .map(_ -> Unit.unit());
    }

    @Override
    public Result<Unit> write(String cgroup, String file, String text) {
        return written(unit.resolve(cgroup).resolve(file),
                       text);
    }

    @Override
    public Result<Option<String>> find(String cgroup, String file) {
        return files.find(cgroup.isEmpty()
                          ? "/" + file
                          : "/" + cgroup + "/" + file);
    }

    @Override
    public Result<Unit> writeProc(long pid, String file, String text) {
        return written(proc.resolve(Long.toString(pid)).resolve(file),
                       text);
    }

    private static Result<Unit> written(Path path, String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.writeString(path, text, StandardOpenOption.WRITE))
                     .map(_ -> Unit.unit());
    }
}

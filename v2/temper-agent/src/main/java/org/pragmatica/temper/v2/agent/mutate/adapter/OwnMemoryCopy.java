package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.CgroupFs;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;


/// The unit's own memory figures, copied by the mutate driver as its last act (#577): `job.sh` execs the driver, so its EXIT trap never runs, and a unit that exits 0 has no cgroup left when `ExecStopPost` runs.
/// The twin of `own_memory` in job.sh: a figure that cannot be copied under exit 0 is left empty (it reads as none, never 0), under another exit it is removed so `ExecStopPost`, in the unit's own cgroup, copies it.
public sealed interface OwnMemoryCopy {
    /// Copies the three figures of the unit's cgroup into `out` and returns `code`. FER: a failed copy never changes the job's exit; the window then reads as none.
    static int kept(CgroupFs cgroups, Path out, int code) {
        return Result.allOf(Stream.of(UnitArgv.OWN_EVENTS, UnitArgv.OWN_PEAK, UnitArgv.OWN_STAT).map(target -> copied(cgroups,
                                                                                                                      out,
                                                                                                                      target,
                                                                                                                      code))).fold(_ -> code,
                                                                                                                                   _ -> code);
    }

    private static Result<Unit> copied(CgroupFs cgroups, Path out, String target, int code) {
        var file = out.resolve(target);

        return cgroups.find("",
                            target.substring("own-".length()))
                      .flatMap(found -> found.fold(() -> absent(file, code),
                                                   text -> written(file, text)))
                      .orElse(() -> absent(file, code));
    }

    private static Result<Unit> written(Path file, String text) {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.writeString(file, text))
                     .map(_ -> Unit.unit());
    }

    private static Result<Unit> absent(Path file, int code) {
        return code == 0
               ? written(file, "")
               : Result.lift(Causes::fromThrowable,
                             () -> Files.deleteIfExists(file))
                       .map(_ -> Unit.unit());
    }

    record unused() implements OwnMemoryCopy {}
}

package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.gc.GcError.Refused;
import org.pragmatica.temper.v2.agent.gc.GcTarget;
import org.pragmatica.temper.v2.agent.seam.HostError.Absent;

import static org.pragmatica.lang.Result.success;
import static org.pragmatica.lang.Unit.unit;


/// Deletes planned targets under the agent's root (WP6). Every name is checked before the first delete, so a refused name deletes
/// nothing; a target that is not there is done; a symlink is removed as a link and never followed.
public sealed interface GcRun {
    static Result<Unit> run(Path root, List<GcTarget> targets) {
        return Result.allOf(targets.stream().map(target -> confined(root, target)).toList()).flatMap(GcRun::removedAll);
    }

    private static Result<Path> confined(Path root, GcTarget target) {
        return isOneEntry(target.name())
               ? success(root.resolve(target.directory()).resolve(target.name()))
               : Refused.refused(target.name()).result();
    }

    private static boolean isOneEntry(String name) {
        return ! name.isEmpty()
               && !name.equals(".")
               && !name.equals("..")
               && name.chars()
                      .noneMatch(c -> c == '/' || c == '\\' || c == 0);
    }

    private static Result<Unit> removedAll(List<Path> paths) {
        return Result.allOf(paths.stream().map(GcRun::removed).toList()).map(_ -> unit());
    }

    /// The entries under `path` and the path itself, deepest first; a symlink is listed as a link (a walk does not follow one).
    private static Result<Unit> removed(Path path) {
        return Result.lift(thrown -> HostAdapters.failure(thrown,
                                                          path.toString()),
                           () -> Files.walk(path))
                     .map(GcRun::deepestFirst)
                     .flatMap(entries -> Result.allOf(entries.stream().map(GcRun::deleted).toList()))
                     .fold(cause -> cause instanceof Absent
                                    ? success(unit())
                                    : cause.<Unit> result(),
                           _ -> success(unit()));
    }

    private static List<Path> deepestFirst(Stream<Path> walk) {
        try (walk) {
            return walk.sorted(Comparator.reverseOrder())
                       .toList();
        }
    }

    private static Result<Unit> deleted(Path entry) {
        return Result.lift(thrown -> HostAdapters.failure(thrown, entry.toString()),
                           () -> Files.delete(entry));
    }

    record unused() implements GcRun {}
}

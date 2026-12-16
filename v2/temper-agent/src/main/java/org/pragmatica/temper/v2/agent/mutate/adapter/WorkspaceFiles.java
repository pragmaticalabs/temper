package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.spec.WorkspaceConfinement;


/// The ONE confinement of a file of the prepared workspace (C-V242-R1 item 3), used by the definitions read and by every read and
/// write of the edits. A file is reachable only when the REAL path of its parent lies inside the workspace's real path (a symlinked
/// directory on the way out is refused) and the final open does not follow a link (a symlink as the file itself is refused). The check
/// sits at the open, each time: the build runs arbitrary code in the workspace between two calls, so an earlier check proves nothing.
/// Marked guess: between the parent check and the open of the same call a parent could still be swapped; only a build could do it
/// and none is running while a definition is applied or restored (the final kill of the previous build has returned).
public sealed interface WorkspaceFiles {
    Fn1<Cause, String> OUTSIDE = WorkspaceConfinement.OUTSIDE;

    /// The file's text, `none` when it is not there.
    static Result<Option<String>> find(Path workspace, String relative) {
        return confined(workspace, relative).flatMap(file -> HostAdapters.findNoFollow(file, relative))
                       .fold(cause -> cause == FileCause.MISSING_PARENT
                                      ? Result.success(Option.<String> none())
                                      : cause.<Option<String>> result(),
                             Result::success);
    }

    /// The file's text replaced by `text`; the file must be there.
    static Result<Unit> write(Path workspace, String relative, String text) {
        return confined(workspace, relative).flatMap(file -> Result.lift(Causes::fromThrowable,
                                                                         (ThrowingFn0<Path>)() -> Files.writeString(file,
                                                                                                                    text,
                                                                                                                    StandardOpenOption.TRUNCATE_EXISTING,
                                                                                                                    StandardOpenOption.WRITE,
                                                                                                                    LinkOption.NOFOLLOW_LINKS)))
                       .map(_ -> Unit.unit());
    }

    /// The file's path below its real parent, which lies inside the workspace's real path. The workspace itself is not a file.
    private static Result<Path> confined(Path workspace, String relative) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>) workspace::toRealPath)
                     .flatMap(root -> resolved(root, relative).flatMap(file -> parentWithin(root, file, relative)))
                     .flatMap(file -> unlinked(file, relative));
    }

    private static Result<Path> resolved(Path root, String relative) {
        return Result.lift(_ -> OUTSIDE.apply(relative),
                           (ThrowingFn0<Path>)() -> root.resolve(relative)
                                                        .normalize());
    }

    private static Result<Path> parentWithin(Path root, Path file, String relative) {
        return Option.option(file.getParent())
                     .toResult(OUTSIDE.apply(relative))
                     .flatMap(parent -> Result.lift(WorkspaceFiles::parentCause,
                                                    (ThrowingFn0<Path>) parent::toRealPath))
                     .flatMap(real -> Verify.ensure(real,
                                                    found -> found.startsWith(root),
                                                    _ -> OUTSIDE.apply(relative)))
                     .map(real -> real.resolve(file.getFileName()));
    }

    /// The file is not itself a link, whatever it points at (a link inside the workspace is refused too, as the NOFOLLOW open would refuse it, but with the one text `OUTSIDE` instead of the JDK's, which differs by platform);
    /// a file that is not there passes, `find` answers `none` and `write` fails on it.
    private static Result<Path> unlinked(Path file, String relative) {
        return HostAdapters.attributes(file,
                                       thrown -> HostAdapters.failure(thrown, relative),
                                       LinkOption.NOFOLLOW_LINKS)
                           .fold(cause -> cause instanceof HostError.Absent
                                          ? Result.success(file)
                                          : cause.<Path> result(),
                                 attributes -> attributes.isSymbolicLink()
                                               ? OUTSIDE.apply(relative).<Path> result()
                                               : Result.success(file));
    }

    /// A directory on the way to the file is not there, so the file is not either (#406: `absent`, not a raw `NoSuchFileException`); `write` still fails on it.
    enum FileCause implements Cause {
        MISSING_PARENT("a directory on the way to the file is not there");
        private final String message;
        FileCause(String message) {
            this.message = message;
        }
        @Override
        public String message() {
            return message;
        }
    }

    private static Cause parentCause(Throwable thrown) {
        return thrown instanceof NoSuchFileException
               ? FileCause.MISSING_PARENT
               : Causes.fromThrowable(thrown);
    }

    record unused() implements WorkspaceFiles {}
}

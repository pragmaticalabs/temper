package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// The sampler's own file on disk (`<out>/<id>/own-pinned.max`, auto-sizing S1). A write goes to a sibling and moves over the file, so a kill leaves the old figures or the new ones, never half of either. The read goes
/// through the host-file seam (the three-way read: an absent file is `none`, an unreadable one a failure) and the file's grammar, as `HostReadGateTest` requires of every read. INVERSE PAIR: the writer's text is
/// `<max bytes>\n<sampled seconds>\n`, which `Grammar.OWN_PINNED_MAX` reads back; a text that does not fit it is a failure the reader reports, never a figure.
public sealed interface OwnPinnedFile {
    String TEMP_SUFFIX = ".tmp";

    /// The file's figures, `none` when the file is not there.
    static Result<Option<HostTable>> read(Path file) {
        return HostText.findWritten(HostAdapters.rootedFiles(Path.of("/")),
                                    Grammar.OWN_PINNED_MAX,
                                    file.toAbsolutePath().toString());
    }

    /// The file's text replaced whole: the directory is made when it is not there.
    static Result<Unit> write(Path file, String text) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>)() -> Files.move(Files.writeString(Files.createDirectories(file.getParent()).resolve(file.getFileName() + TEMP_SUFFIX),
                                                                                 text),
                                                               file,
                                                               StandardCopyOption.ATOMIC_MOVE,
                                                               StandardCopyOption.REPLACE_EXISTING))
                     .mapToUnit();
    }

    record unused() implements OwnPinnedFile {}
}

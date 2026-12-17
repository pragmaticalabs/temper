package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.mutate.BuildLog;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The control's errors, read from the build log the builds append to (#457). The control is the first build of the run and a red control ends it, so the whole log is the control's.
/// FER (degrade forward): a log that cannot be read has no quotable error, so the control is still red with its leg named and the quote says the log held none; the leg is decided
/// by the control's own run and not by the log, so no verdict changes. Pinned by `FileBuildLogTest`.
public record FileBuildLog(Path log) implements BuildLog {
    public FileBuildLog(Path log) {
        this.log = log;
        Components.nonNull(this);
    }

    public static FileBuildLog fileBuildLog(Path log) {
        return new FileBuildLog(log);
    }

    @Override
    public LogErrors errors() {
        return HostAdapters.bytes(log, Causes::fromThrowable)
                           .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                           .map(text -> LogErrors.logErrors(HostText.firstCompilerError(text),
                                                            HostText.firstMavenError(text)))
                           .fold(_ -> LogErrors.logErrors(Option.none(),
                                                          Option.none()),
                                 errors -> errors);
    }
}

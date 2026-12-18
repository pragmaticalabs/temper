package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.Notes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One line appended to the build log `<out>/mutate.log` (#449), after the mutant's output the build already wrote there.
public record LogNotes(Path log) implements Notes {
    public LogNotes(Path log) {
        this.log = log;
        Components.nonNull(this);
    }

    public static LogNotes logNotes(Path log) {
        return new LogNotes(log);
    }

    @Override
    public Result<Unit> note(String line) {
        return Result.lift(Causes::fromThrowable,
                           () -> Files.writeString(log,
                                                   line + "\n",
                                                   StandardOpenOption.CREATE,
                                                   StandardOpenOption.APPEND))
                     .map(_ -> Unit.unit());
    }
}

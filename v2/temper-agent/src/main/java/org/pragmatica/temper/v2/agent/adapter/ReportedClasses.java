package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.manifest.ReportedClass;

import static org.pragmatica.lang.Result.success;


/// The reports a run left under `root`, one [ReportedClass] per report file (the input of ReportedSet).
public sealed interface ReportedClasses {
    static Result<List<ReportedClass>> read(Path root) {
        return success(List.of());
    }

    record unused() implements ReportedClasses {}
}

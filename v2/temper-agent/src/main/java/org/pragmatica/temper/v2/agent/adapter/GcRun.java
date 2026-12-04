package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.gc.GcTarget;

import static org.pragmatica.lang.Result.success;


/// Deletes planned targets under the agent's root, confined to it. STUB for the red run: deletes nothing.
public sealed interface GcRun {
    static Result<Unit> run(Path root, List<GcTarget> targets) {
        return success(Unit.unit());
    }

    record unused() implements GcRun {}
}

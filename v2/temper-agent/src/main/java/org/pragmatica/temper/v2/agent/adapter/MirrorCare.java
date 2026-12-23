package org.pragmatica.temper.v2.agent.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;

import static org.pragmatica.lang.Unit.unit;


public final class MirrorCare {
    private MirrorCare() {}

    public static MirrorCare untouched() {
        return new MirrorCare();
    }

    public static MirrorCare mirrorCare(CommandRunner host, String uid, Failures failures) {
        return new MirrorCare();
    }

    public Result<Unit> cleared(Path mirror, Option<Path> worktree) {
        return Result.success(unit());
    }
}

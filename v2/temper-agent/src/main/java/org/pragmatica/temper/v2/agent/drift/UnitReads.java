package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// D676: `temper-docker.service`'s `OOMScoreAdjust` and the user manager's cgroup path (under `temper.slice`).
sealed interface UnitReads {
    long DOCKER_OOM_SCORE_ADJUST = -950;
    String QUEUE_PREFIX = "/temper.slice/";
    String UNIFIED = "0::";

    static Result<List<String>> differences(HostFiles files, CommandRunner runner, long managerPid) {
        return Result.all(dockerAdjust(runner), managerPath(files, managerPid)).map(Differences::concat);
    }

    private static Result<List<String>> dockerAdjust(CommandRunner runner) {
        return Commands.succeeded(runner,
                                  List.of("systemctl",
                                          "--user",
                                          "show",
                                          "temper-docker.service",
                                          "--property=OOMScoreAdjust",
                                          "--value"))
                       .flatMap(text -> HostText.number("temper-docker OOMScoreAdjust", text))
                       .map(actual -> Differences.unless(actual == DOCKER_OOM_SCORE_ADJUST,
                                                         "temper-docker.service OOMScoreAdjust is " + actual
                                                        + ", not " + DOCKER_OOM_SCORE_ADJUST));
    }

    private static Result<List<String>> managerPath(HostFiles files, long managerPid) {
        return files.read(HostPath.PROC_CGROUP.of(managerPid))
                    .flatMap(UnitReads::unifiedPath)
                    .map(path -> Differences.unless(path.startsWith(QUEUE_PREFIX),
                                                    "the user manager is in " + path + ", not under temper.slice"));
    }

    private static Result<String> unifiedPath(String text) {
        return Option.from(text.lines().filter(line -> line.startsWith(UNIFIED)).findFirst())
                     .map(line -> line.substring(UNIFIED.length())
                                      .trim())
                     .toResult(HostError.Malformed.malformed("manager cgroup", "no cgroup v2 row"));
    }

    record unused() implements UnitReads {}
}

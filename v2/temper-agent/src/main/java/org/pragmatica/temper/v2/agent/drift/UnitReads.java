package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// D676: `temper-docker.service`'s `OOMScoreAdjust` and the user manager's cgroup path (under `temper.slice`).
sealed interface UnitReads {
    long DOCKER_OOM_SCORE_ADJUST = -950;
    String QUEUE_PREFIX = "/temper.slice/";

    static Result<List<String>> differences(HostFiles files, CommandRunner runner, long managerPid) {
        return Result.all(dockerAdjust(runner), managerPath(files, managerPid)).map(Differences::concat);
    }

    private static Result<List<String>> dockerAdjust(CommandRunner runner) {
        return Commands.number(runner,
                               "temper-docker OOMScoreAdjust",
                               List.of("systemctl",
                                       "--user",
                                       "show",
                                       "temper-docker.service",
                                       "--property=OOMScoreAdjust",
                                       "--value"))
                       .map(actual -> Differences.unless(actual == DOCKER_OOM_SCORE_ADJUST,
                                                         "temper-docker.service OOMScoreAdjust is " + actual
                                                        + ", not " + DOCKER_OOM_SCORE_ADJUST));
    }

    private static Result<List<String>> managerPath(HostFiles files, long managerPid) {
        return Manager.alive(managerPid,
                             HostText.read(files, HostPath.PROC_CGROUP, managerPid))
                      .flatMap(HostTable::text)
                      .map(path -> Differences.unless(path.startsWith(QUEUE_PREFIX),
                                                      "the user manager is in " + path + ", not under temper.slice"));
    }

    record unused() implements UnitReads {}
}

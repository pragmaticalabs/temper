package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;

import static org.pragmatica.lang.Result.success;


/// IP's rootless read (D699-701): `docker info` on the user's socket lists `name=rootless` in `SecurityOptions` and
/// `/var/lib/temper-docker` as its root; a rootful daemon installed by hand in its place is drift. The `--format` template and
/// its output shape (`<SecurityOptions json> <DockerRootDir>`) are this lane's spelling (GAP-6).
sealed interface Rootless {
    String OPTION = "\"name=rootless\"";
    String ROOT_DIR = "/var/lib/temper-docker";

    static Result<List<String>> differences(CommandRunner runner, long uid) {
        return Commands.succeeded(runner,
                                  List.of("docker",
                                          "-H",
                                          "unix:///run/user/" + uid + "/docker.sock",
                                          "info",
                                          "--format",
                                          "{{json .SecurityOptions}} {{.DockerRootDir}}"))
                       .flatMap(Rootless::compare);
    }

    private static Result<List<String>> compare(String info) {
        var split = info.lastIndexOf(' ');

        return split < 0
               ? HostError.Malformed.malformed("docker info", info).result()
               : success(Differences.concat(Differences.unless(info.substring(0, split).contains(OPTION),
                                                               "temper-docker is not rootless"),
                                            Differences.unless(info.substring(split + 1).equals(ROOT_DIR),
                                                               "temper-docker root is not " + ROOT_DIR)));
    }

    record unused() implements Rootless {}
}

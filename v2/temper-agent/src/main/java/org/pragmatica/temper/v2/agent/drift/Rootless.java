package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;


/// IP's rootless read (D699-701): `docker info` on the user's socket lists `name=rootless` in `SecurityOptions` and
/// the data root the caller names (`ops/v2/provision/docker-root`, read by `DockerRoot`) as its root; a rootful daemon installed by hand in its place is drift. The two facts are two
/// `docker info --format` calls, each printing one value, so no output is split by hand (`HostReadGateTest`, PARSE); the
/// `--format` templates are this lane's spelling (GAP-6).
public sealed interface Rootless {
    String OPTION = "\"name=rootless\"";

    static Result<List<String>> differences(CommandRunner runner, long uid, String rootDir) {
        return Result.all(info(runner, uid, "{{json .SecurityOptions}}"), info(runner, uid, "{{.DockerRootDir}}")).map((options, root) -> compare(options,
                                                                                                                                                  root,
                                                                                                                                                  rootDir));
    }

    private static Result<String> info(CommandRunner runner, long uid, String template) {
        return Commands.succeeded(runner,
                                  List.of("docker",
                                          "-H",
                                          "unix:///run/user/" + uid + "/docker.sock",
                                          "info",
                                          "--format",
                                          template));
    }

    private static List<String> compare(String securityOptions, String rootDir, String expected) {
        return Differences.concat(Differences.unless(securityOptions.contains(OPTION),
                                                     "temper-docker SecurityOptions is " + securityOptions
                                                    + ", the terms say it has " + OPTION),
                                  Differences.unless(rootDir.equals(expected),
                                                     "temper-docker DockerRootDir is " + rootDir
                                                    + ", the terms say " + expected));
    }

    record unused() implements Rootless {}
}

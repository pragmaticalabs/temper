package org.pragmatica.temper.v2.agent.drift;

import java.util.Arrays;
import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostText;

import static org.pragmatica.lang.Result.success;


/// IP's docker-group reads (D689-692). The gid is the one of `/run/docker.sock` (`stat -c %g`). Drift when the manager's live
/// set or the agent's own live set holds it, when `getent group <gid>` lists `temper`, or when it is `temper`'s primary gid.
sealed interface GroupReads {
    String USER = "temper";
    int NO_ROW = 2;

    static Result<List<String>> differences(HostFiles files, CommandRunner runner, ProcStatus self, long managerPid) {
        return Commands.succeeded(runner,
                                  List.of("stat", "-c", "%g", "/run/docker.sock"))
                       .flatMap(text -> HostText.number("docker.sock gid", text))
                       .flatMap(gid -> forGid(files, runner, self, managerPid, gid));
    }

    private static Result<List<String>> forGid(HostFiles files,
                                               CommandRunner runner,
                                               ProcStatus self,
                                               long managerPid,
                                               long gid) {
        return Result.all(manager(files, managerPid, gid),
                          database(runner, gid))
                     .map(Differences::concat)
                     .map(found -> Differences.concat(Differences.unless(!self.holds(gid),
                                                                         "live groups of the agent hold gid " + gid),
                                                      found));
    }

    private static Result<List<String>> manager(HostFiles files, long managerPid, long gid) {
        return ProcStatus.procStatus(files,
                                     HostPath.PROC_STATUS.of(managerPid))
                         .map(status -> Differences.unless(!status.holds(gid),
                                                           "live groups of the user manager hold gid " + gid));
    }

    private static Result<List<String>> database(CommandRunner runner, long gid) {
        return Result.all(members(runner, gid), primaryGid(runner)).map((members, primary) -> Differences.concat(Differences.unless(!members.contains(USER),
                                                                                                                                    "group database: getent group " + gid
                                                                                                                                   + " lists " + USER),
                                                                                                                 Differences.unless(primary != gid,
                                                                                                                                    "primary gid of " + USER
                                                                                                                                   + " is " + gid)));
    }

    /// The members of the group; a gid with no database row (`getent` exits 2) has none.
    private static Result<List<String>> members(CommandRunner runner, long gid) {
        return runner.run(List.of("getent",
                                  "group",
                                  String.valueOf(gid)))
                     .flatMap(result -> members(result, gid));
    }

    private static Result<List<String>> members(CommandOutput result, long gid) {
        return result.exit() == 0
               ? memberNames(result.output().trim())
               : noRow(result.exit(), gid);
    }

    private static Result<List<String>> noRow(int exit, long gid) {
        return exit == NO_ROW
               ? success(List.of())
               : HostError.Malformed.malformed("getent group " + gid, "exit " + exit).result();
    }

    private static String[] fields(String row) {
        return row.split(":", -1);
    }

    private static Result<List<String>> memberNames(String row) {
        var fields = fields(row);

        return fields.length == 4
               ? success(Arrays.stream(fields[3].split(",")).map(String::trim).toList())
               : HostError.Malformed.malformed("getent group row", row).result();
    }

    private static Result<Long> primaryGid(CommandRunner runner) {
        return Commands.succeeded(runner,
                                  List.of("getent", "passwd", USER))
                       .map(GroupReads::fields)
                       .flatMap(GroupReads::gidField);
    }

    private static Result<Long> gidField(String[] fields) {
        return fields.length >= 4
               ? HostText.number("getent passwd gid", fields[3])
               : HostError.Malformed.malformed("getent passwd row",
                                               String.join(":", fields))
                                    .result();
    }

    record unused() implements GroupReads {}
}

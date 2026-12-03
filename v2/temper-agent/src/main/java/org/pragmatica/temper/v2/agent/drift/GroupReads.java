package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostRecords;
import org.pragmatica.temper.v2.agent.seam.HostRecords.Database;
import org.pragmatica.temper.v2.agent.seam.HostTable;

import static org.pragmatica.lang.Result.success;


/// IP's docker-group reads (D689-692). The gid is the one of `/run/docker.sock` (`stat -c %g`). Drift when the manager's live
/// set or the agent's own live set holds it, when `getent group <gid>` lists `temper`, or when it is `temper`'s primary gid.
sealed interface GroupReads {
    String USER = "temper";
    String MEMBERS = "members";
    String GID = "gid";

    static Result<List<String>> differences(HostFiles files, CommandRunner runner, ProcStatus self, long managerPid) {
        return Commands.number(runner,
                               "docker.sock gid",
                               List.of("stat", "-c", "%g", "/run/docker.sock"))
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
        return ProcStatus.procStatus(files, managerPid).map(status -> Differences.unless(!status.holds(gid),
                                                                                         "live groups of the user manager hold gid " + gid));
    }

    private static Result<List<String>> database(CommandRunner runner, long gid) {
        return Result.all(listsUser(runner, gid), primaryGid(runner)).map((listed, primary) -> Differences.concat(Differences.unless(!listed,
                                                                                                                                     "group database: getent group " + gid
                                                                                                                                    + " lists " + USER),
                                                                                                                  Differences.unless(primary != gid,
                                                                                                                                     "primary gid of " + USER
                                                                                                                                    + " is " + gid)));
    }

    /// Whether the group database lists the user among the members of the gid's group. A gid with no database record (`getent` exits 2)
    /// lists nobody: that is the answer of the absent record, not a member list that happens to be empty.
    private static Result<Boolean> listsUser(CommandRunner runner, long gid) {
        return HostRecords.find(runner,
                                Database.GROUP,
                                String.valueOf(gid))
                          .flatMap(found -> found.fold(() -> success(false),
                                                       GroupReads::lists));
    }

    private static Result<Boolean> lists(HostTable group) {
        return group.names(MEMBERS)
                    .map(members -> members.contains(USER));
    }

    private static Result<Long> primaryGid(CommandRunner runner) {
        return HostRecords.read(runner, Database.PASSWD, USER).flatMap(passwd -> passwd.plain(GID));
    }

    record unused() implements GroupReads {}
}

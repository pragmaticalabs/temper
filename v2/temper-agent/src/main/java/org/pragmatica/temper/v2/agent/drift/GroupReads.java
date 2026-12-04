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
/// set or the agent's own live set holds it, when `getent group <gid>` lists `temper`, when it is `temper`'s primary gid, or when
/// `temper`'s passwd row is missing or is not the agent's own uid's.
sealed interface GroupReads {
    String USER = "temper";
    String MEMBERS = "members";
    String UID = "uid";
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
                          database(runner,
                                   gid,
                                   self.uid()))
                     .map(Differences::concat)
                     .map(found -> Differences.concat(Differences.unless(!self.holds(gid),
                                                                         "live groups of the agent hold gid " + gid),
                                                      found));
    }

    private static Result<List<String>> manager(HostFiles files, long managerPid, long gid) {
        return Manager.alive(managerPid,
                             ProcStatus.procStatus(files, managerPid))
                      .map(status -> Differences.unless(!status.holds(gid),
                                                        "live groups of the user manager hold gid " + gid));
    }

    private static Result<List<String>> database(CommandRunner runner, long gid, long uid) {
        return Result.all(listsUser(runner, gid), account(runner, gid, uid)).map((listed, account) -> Differences.concat(Differences.unless(!listed,
                                                                                                                                            "group database: getent group " + gid
                                                                                                                                           + " lists " + USER),
                                                                                                                         account));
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

    /// The passwd row of `temper`, against the agent that reads it. No row at all is a difference from the terms (the terms name the
    /// account, and an account the database does not have is not the one they describe), never `Absent` and never quiet. A row whose
    /// uid is not the agent's own is another account's: the primary gid read from it says nothing about the agent, so that is
    /// a difference too.
    private static Result<List<String>> account(CommandRunner runner, long gid, long uid) {
        return HostRecords.find(runner, Database.PASSWD, USER).flatMap(found -> found.fold(() -> success(noRow()),
                                                                                           row -> rowDifferences(row,
                                                                                                                 gid,
                                                                                                                 uid)));
    }

    private static List<String> noRow() {
        return List.of("group database: getent passwd " + USER + " has no row");
    }

    private static Result<List<String>> rowDifferences(HostTable row, long gid, long uid) {
        return Result.all(row.plain(UID),
                          row.plain(GID))
                     .map((rowUid, primary) -> Differences.concat(Differences.unless(rowUid == uid,
                                                                                     "the passwd row of " + USER
                                                                                    + " has uid " + rowUid
                                                                                    + ", the agent runs as uid " + uid),
                                                                  Differences.unless(primary != gid,
                                                                                     "primary gid of " + USER
                                                                                    + " is " + gid)));
    }

    record unused() implements GroupReads {}
}

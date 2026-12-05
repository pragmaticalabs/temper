package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostRecords;
import org.pragmatica.temper.v2.agent.seam.HostRecords.Database;
import org.pragmatica.temper.v2.agent.seam.HostTable;

import static org.pragmatica.lang.Result.success;


/// The group set of uid `temper` is {`temper`} and nothing else (S6, "jobs never reach the system docker"; C-134N(4), C-134N-F4F6
/// pick (2): the agent reads it at every poll, and root's drift-read reads it independently). Drift when the group database gives
/// `temper` a group beside its own (`id -Gn temper`; each extra group is named) or does not give it its own, when the live groups of
/// the user manager or of the agent hold a gid other than `temper`'s primary gid, or when `temper`'s passwd row is missing or is not
/// the agent's own uid's. A set that cannot be read fails the read, never a quiet one.
sealed interface GroupReads {
    String USER = "temper";
    String UID = "uid";
    String GID = "gid";

    static Result<List<String>> differences(HostFiles files, CommandRunner runner, ProcStatus self, long managerPid) {
        return Result.all(HostRecords.groupsOf(runner, USER),
                          manager(files, managerPid))
                     .flatMap((names, status) -> account(runner, self, status).map(found -> Differences.concat(setDifferences(names),
                                                                                                               found)));
    }

    private static Result<ProcStatus> manager(HostFiles files, long managerPid) {
        return Manager.alive(managerPid, ProcStatus.procStatus(files, managerPid));
    }

    /// The set the group database gives `temper`, against {`temper`}: its own group missing, and every group beside it, by name.
    private static List<String> setDifferences(List<String> names) {
        return Differences.concat(Differences.unless(names.contains(USER),
                                                     "group set of " + USER + " lacks its own group, it is " + names),
                                  Differences.unless(names.stream().allMatch(USER::equals),
                                                     "group set of " + USER
                                                    + " is not {" + USER
                                                    + "}: also in " + String.join(", ", extras(names))));
    }

    private static List<String> extras(List<String> names) {
        return names.stream()
                    .filter(name -> !USER.equals(name))
                    .toList();
    }

    /// The passwd row of `temper`, against the agent that reads it. No row at all is a difference from the terms (the terms name the
    /// account, and an account the database does not have is not the one they describe), never `Absent` and never quiet. A row whose
    /// uid is not the agent's own is another account's: the primary gid read from it says nothing about the agent, so that is
    /// a difference too. The primary gid is what the live groups of the manager and of the agent are held against.
    private static Result<List<String>> account(CommandRunner runner, ProcStatus self, ProcStatus manager) {
        return HostRecords.find(runner, Database.PASSWD, USER).flatMap(found -> found.fold(() -> success(noRow()),
                                                                                           row -> rowDifferences(row,
                                                                                                                 self,
                                                                                                                 manager)));
    }

    private static List<String> noRow() {
        return List.of("group database: getent passwd " + USER + " has no row");
    }

    private static Result<List<String>> rowDifferences(HostTable row, ProcStatus self, ProcStatus manager) {
        return Result.all(row.plain(UID),
                          row.plain(GID))
                     .map((rowUid, primary) -> Differences.concat(Differences.unless(rowUid == self.uid(),
                                                                                     "the passwd row of " + USER
                                                                                    + " has uid " + rowUid
                                                                                    + ", the agent runs as uid " + self.uid()),
                                                                  Differences.concat(live("agent", self, primary),
                                                                                     live("user manager",
                                                                                          manager,
                                                                                          primary))));
    }

    private static List<String> live(String whose, ProcStatus status, long primary) {
        return Differences.concat(beyondPrimary(whose, primary, status.beyond(primary)),
                                  gidsBeyondPrimary(whose, primary, status.gidsBeyond(primary)));
    }

    /// `Groups:` lists only the supplementary groups, so a process whose primary gid is another group (docker's) reads clean
    /// there: `Gid:` carries it, and all four of its fields must be `temper`'s gid.
    private static List<String> gidsBeyondPrimary(String whose, long primary, List<Long> beyond) {
        return Differences.unless(beyond.isEmpty(),
                                  "gid fields of the " + whose
                                 + " hold " + beyond
                                 + ", not the primary gid " + primary
                                 + " of " + USER);
    }

    private static List<String> beyondPrimary(String whose, long primary, List<Long> beyond) {
        return Differences.unless(beyond.isEmpty(),
                                  "live groups of the " + whose
                                 + " hold gids " + beyond
                                 + " beyond the primary gid " + primary
                                 + " of " + USER);
    }

    record unused() implements GroupReads {}
}

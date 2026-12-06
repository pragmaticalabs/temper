package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;

import static org.pragmatica.lang.Result.success;


/// A process's `/proc/<pid>/status`, read for the real uid, the four gids (real, effective, saved, filesystem) and the
/// supplementary groups (the live set of IP's D1). `Groups:` lists only the supplementary groups, so the primary gid is read from
/// `Gid:` (G4, CTO ruling). The file is read by the one parser against `Grammar.PROC_STATUS` (C-S2-PARSE): `Uid:`, `Gid:` and
/// `Groups:` are the keys read, every other line is checked against the generic form only.
record ProcStatus(long uid, List<Long> gids, List<Long> groups) {
    private static final int GID_FIELDS = 4;

    ProcStatus(long uid, List<Long> gids, List<Long> groups) {
        gids = List.copyOf(gids);
        groups = List.copyOf(groups);
        this.uid = uid;
        this.gids = gids;
        this.groups = groups;
        Components.nonNull(this);
    }

    static ProcStatus procStatus(long uid, List<Long> gids, List<Long> groups) {
        return new ProcStatus(uid, gids, groups);
    }

    /// The agent's own status, `/proc/self/status`.
    static Result<ProcStatus> procStatus(HostFiles files) {
        return HostText.read(files, HostPath.PROC_SELF_STATUS).flatMap(ProcStatus::procStatus);
    }

    /// The status of the process with the pid.
    static Result<ProcStatus> procStatus(HostFiles files, long pid) {
        return HostText.read(files, HostPath.PROC_STATUS, pid).flatMap(ProcStatus::procStatus);
    }

    /// The groups of the live set that are not `own` (the primary gid of the account the set belongs to): none for a set of that
    /// gid alone and for an empty one.
    List<Long> beyond(long own) {
        return groups.stream()
                     .filter(gid -> gid != own)
                     .toList();
    }

    /// The gid fields of the live set that are not `own`, each gid once: none when all four are `own`.
    List<Long> gidsBeyond(long own) {
        return gids.stream()
                   .filter(gid -> gid != own)
                   .distinct()
                   .toList();
    }

    private static Result<ProcStatus> procStatus(HostTable table) {
        return Result.all(table.plain("Uid"),
                          table.tokens("Gid").flatMap(ProcStatus::fourGids),
                          table.tokens("Groups"))
                     .map((uid, gids, groups) -> procStatus(uid, gids, groups));
    }

    /// `Gid:` is four ids; any other count is a line the kernel did not write, unread and never green.
    private static Result<List<Long>> fourGids(List<Long> gids) {
        return gids.size() == GID_FIELDS
               ? success(gids)
               : HostError.Malformed.malformed("Gid",
                                               "expected " + GID_FIELDS + " ids, found " + gids.size())
                                    .result();
    }
}

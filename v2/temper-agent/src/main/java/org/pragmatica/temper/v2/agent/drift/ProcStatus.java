package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;
import org.pragmatica.temper.v2.protocol.check.Components;


/// A process's `/proc/<pid>/status`, read for the real uid and the supplementary groups (the live set of IP's D1). The file is
/// read by the one parser against `Grammar.PROC_STATUS` (C-S2-PARSE): `Uid:` and `Groups:` are the keys read, every other line is
/// checked against the generic form only.
record ProcStatus(long uid, List<Long> groups) {
    ProcStatus(long uid, List<Long> groups) {
        groups = List.copyOf(groups);
        this.uid = uid;
        this.groups = groups;
        Components.nonNull(this);
    }

    static ProcStatus procStatus(long uid, List<Long> groups) {
        return new ProcStatus(uid, groups);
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

    private static Result<ProcStatus> procStatus(HostTable table) {
        return Result.all(table.plain("Uid"),
                          table.tokens("Groups"))
                     .map((uid, groups) -> procStatus(uid, groups));
    }
}

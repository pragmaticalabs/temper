package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTree;


/// AD0's drift guard (D675-703) and `foreign-in-queue`, read together at every poll as uid `temper`. Any difference from the
/// terms sets `H=0` and raises `partition-drift`; a child of `temper.slice` that is not the party's is counted and alarmed
/// only. A read that cannot be made fails the whole read: the poll loop (WP5) turns that into `H=0`, never into a quiet guard.
public sealed interface Drift {
    static Result<DriftReading> read(HostFiles files, HostTree tree, CommandRunner runner, DriftTerms terms) {
        return ProcStatus.procStatus(files,
                                     HostPath.PROC_SELF_STATUS.path())
                         .flatMap(self -> withSelf(files, tree, runner, terms, self));
    }

    private static Result<DriftReading> withSelf(HostFiles files,
                                                 HostTree tree,
                                                 CommandRunner runner,
                                                 DriftTerms terms,
                                                 ProcStatus self) {
        return Manager.pid(runner,
                           self.uid())
                      .flatMap(pid -> assemble(files, tree, runner, terms, self, pid));
    }

    private static Result<DriftReading> assemble(HostFiles files,
                                                 HostTree tree,
                                                 CommandRunner runner,
                                                 DriftTerms terms,
                                                 ProcStatus self,
                                                 long managerPid) {
        return Result.all(differences(files, tree, runner, terms, self, managerPid),
                          QueueChildren.foreign(tree,
                                                self.uid()))
                     .map(DriftReading::driftReading);
    }

    private static Result<List<String>> differences(HostFiles files,
                                                    HostTree tree,
                                                    CommandRunner runner,
                                                    DriftTerms terms,
                                                    ProcStatus self,
                                                    long managerPid) {
        return Result.allOf(List.of(SliceReads.differences(files, terms),
                                    UnitReads.differences(files, runner, managerPid),
                                    GroupReads.differences(files, runner, self, managerPid),
                                    EntryPoints.differences(files, runner),
                                    Rootless.differences(runner, self.uid()),
                                    RootChildren.differences(files, tree))).map(Differences::flatten);
    }

    record unused() implements Drift {}
}

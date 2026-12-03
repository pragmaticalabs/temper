package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTree;


/// `foreign-in-queue` (D702-704): a child of `temper.slice` that is not `user@<T>.service`, `temper-iso-*.slice` or
/// `temper-bg.slice`. It is only listed: the residue already counts its bytes (`pinned(temper.slice)` less the agent and the
/// jobs), and nothing here can remove it, because the seams this lane reads through hold no write.
sealed interface QueueChildren {
    String BREAK_GLASS = "temper-bg.slice";
    String ISOLATED_PREFIX = "temper-iso-";
    String SLICE_SUFFIX = ".slice";

    static Result<List<String>> foreign(HostTree tree, long uid) {
        return tree.children(HostPath.CGROUP_DIR.in(Cgroups.QUEUE))
                   .map(names -> notOurs(names, uid));
    }

    private static List<String> notOurs(List<String> names, long uid) {
        return names.stream()
                    .filter(name -> !ours(name, uid))
                    .toList();
    }

    private static boolean ours(String name, long uid) {
        return name.equals("user@" + uid + ".service") || name.equals(BREAK_GLASS) || isolated(name);
    }

    private static boolean isolated(String name) {
        return name.startsWith(ISOLATED_PREFIX) && name.endsWith(SLICE_SUFFIX);
    }

    record unused() implements QueueChildren {}
}

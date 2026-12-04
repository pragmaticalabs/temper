package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// The write seam over the unit's cgroup subtree (G3: `HostFiles` is read-only by design). A cgroup is named relative to the
/// unit's own cgroup, `""` being the unit itself, `driver` and `m-<mid>` its children. The production adapter (WP3) is rooted at
/// the unit's delegated directory; a test passes a recording fake.
public interface CgroupFs {
    Result<Unit> create(String cgroup);
    Result<Unit> write(String cgroup, String file, String text);
    Result<String> read(String cgroup, String file);
    /// A write into `/proc/<pid>/<file>` (`oom_score_adj`).
    Result<Unit> writeProc(long pid, String file, String text);
}

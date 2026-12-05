package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.agent.seam.HostError;


/// The write seam over the unit's cgroup subtree (G3: `HostFiles` is read-only by design). A cgroup is named relative to the
/// unit's own cgroup, `""` being the unit itself, `driver` and `m-<mid>` its children. The production adapter (WP3) is rooted at
/// the unit's delegated directory; a test passes a recording fake.
public interface CgroupFs {
    Result<Unit> create(String cgroup);
    Result<Unit> write(String cgroup, String file, String text);
    /// The three-way read, as `HostFiles.find`: the file's text (`some`), proof that it is not there (`none`), or a failure
    /// `HostError.Unreadable` for every other way the read can end, a file that cannot be read (mode 000) included.
    Result<Option<String>> find(String cgroup, String file);

    /// The file's text; a file that is not there is `HostError.Absent`, one that cannot be read stays `Unreadable`.
    default Result<String> read(String cgroup, String file) {
        return find(cgroup, file).flatMap(text -> text.toResult(HostError.Absent.absent(path(cgroup, file))));
    }

    /// A write into `/proc/<pid>/<file>` (`oom_score_adj`).
    Result<Unit> writeProc(long pid, String file, String text);

    private static String path(String cgroup, String file) {
        return cgroup.isEmpty()
               ? file
               : cgroup + "/" + file;
    }
}

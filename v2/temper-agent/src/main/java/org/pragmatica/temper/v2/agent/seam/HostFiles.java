package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The root-path seam: every read the agent makes of `/sys`, `/proc` and the cgroup tree goes through it, by the path as
/// the host spells it (`/proc/meminfo`). Production roots it at `/` (`HostAdapters.rootedFiles`); a unit test roots it at a
/// temp directory holding fake files, so no test reads the machine it runs on.
public interface HostFiles {
    /// The file's text, or `none` when the file is not there. A file that is there and cannot be read is a failure.
    Result<Option<String>> find(String path);

    /// The file's text; a file that is not there is a failure.
    default Result<String> read(String path) {
        return find(path).flatMap(text -> text.toResult(HostError.Absent.absent(path)));
    }
}

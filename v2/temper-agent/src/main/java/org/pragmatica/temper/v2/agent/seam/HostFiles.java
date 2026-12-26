package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The root-path seam: every read the agent makes of `/sys`, `/proc` and the cgroup tree goes through it, by the path as
/// the host spells it (the `HostPath` table). Production roots it at `/` (`HostAdapters.rootedFiles`); a unit test roots it at a
/// temp directory holding fake files, so no test reads the machine it runs on.
public interface HostFiles {
    /// The one three-way read (C-S2-HOSTREAD M2): the file's text (`some`), proof that the file is not there (`none`: the host
    /// answered no such file or directory), or a failure `HostError.Unreadable` for every other way the read can end, a
    /// file that cannot be seen included. No caller asks "does it exist" first: that question answers `false` for "cannot
    /// see".
    Result<Option<String>> find(String path);
    /// The three-way presence read for a file that is not read as text (an archive, an upload): `true` when the host answers its attributes,
    /// `false` when it answers no such file or directory, and a failure `HostError.Unreadable` for every other way the question can
    /// end (a directory above it that cannot be entered, an I/O error). Nothing is decoded, so a binary is present, and nothing
    /// is probed, so "cannot see" is never `false`. A file that is there but not executable is present: whether it can be run is
    /// the run's own answer.
    Result<Boolean> present(String path);

    /// The file's text; a file that is not there is a failure.
    default Result<String> read(String path) {
        return find(path).flatMap(text -> text.toResult(HostError.Absent.absent(path)));
    }
}

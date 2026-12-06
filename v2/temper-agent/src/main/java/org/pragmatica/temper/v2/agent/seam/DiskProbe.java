package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Result;


/// The statfs seam: the filesystem holding `path`, as two reads. `device` is its `st_dev`, so two paths on one filesystem are told
/// apart from two filesystems and the free bytes of one are read once (C-AD9-FS); `freeBytes` is the bytes free for unprivileged use
/// on it. A unit test answers with numbers.
public interface DiskProbe {
    Result<Long> device(String path);
    Result<Long> freeBytes(String path);
}

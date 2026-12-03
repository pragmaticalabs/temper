package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Result;


/// The statfs seam: the bytes free for unprivileged use on the filesystem holding `path`. A unit test answers with a number.
public interface DiskProbe {
    Result<Long> freeBytes(String path);
}

package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.poll.PollBody;


/// SEAM (job book WP3, window WP2, drift WP6, guards): the agent's whole state as one poll body, built at every poll from the
/// book (`accepted[]`, `held[]`, `refused[]`, `unknown[]`, `sealed[]`), the headroom and the guards. `epoch` is what the agent
/// owns, `0` before its first admission. A failure here sends no poll; the next period tries again.
public interface PollSource {
    Result<PollBody> snapshot(long epoch);
}

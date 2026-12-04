package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// The epoch the agent owns (design 5.1: stored in `~/.temper/epoch`, survives restarts). `0` is none yet: the first admission
/// or, after a `410`, the wait for a readmit.
public interface EpochStore {
    Result<Long> read();
    Result<Unit> write(long epoch);
}

package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.drift.DriftReading;


/// SEAM (drift guard): what the drift guard reads at this poll. A read that cannot be made fails; it is never a quiet guard.
public interface DriftSource {
    Result<DriftReading> read();
}

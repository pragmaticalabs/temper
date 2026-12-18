package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// Where the driver says one line about a finished mutant, after that mutant's own output (the build log, `<out>/mutate.log`).
public interface Notes {
    Result<Unit> note(String line);
}

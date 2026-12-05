package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;


/// Where a finished wait leaves its `WaitResult`: the file at `path`, whole or not at all (the adapter's `ResultFile`).
public interface ResultSink {
    Result<Unit> write(String path, WaitResult result);
}

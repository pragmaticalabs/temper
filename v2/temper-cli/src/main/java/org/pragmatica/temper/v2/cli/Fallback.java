package org.pragmatica.temper.v2.cli;

import java.time.InstantSource;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;


/// What a `wait` that could not get its environment (no controller file, an untrusted one, no url or key in it, or `TEMPER_URL` / `TEMPER_KEY` set) leaves its result file with: the sink
/// and the clock of a refused run. The adapter supplies the production one; a run with no controller configured has none, and a
/// refused `wait` then says its file was not written.
public record Fallback(ResultSink results, InstantSource clock) {
    public static final Fallback NONE = new Fallback((_, _) -> Causes.cause("no result file is configured").<Unit> result(),
                                                     InstantSource.system());

    public static Fallback fallback(ResultSink results, InstantSource clock) {
        return new Fallback(results, clock);
    }
}

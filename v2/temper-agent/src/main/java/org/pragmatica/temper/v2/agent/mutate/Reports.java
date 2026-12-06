package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;


/// What ONE build's own test reports say (MU3: its reports are moved aside before the next build, so a stale class cannot appear).
/// Marked guess: S4's report scan replaces the production adapter once it lands.
public interface Reports {
    Result<OwnRun> collect(int exitCode);
}

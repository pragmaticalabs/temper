package org.pragmatica.temper.v2.agent.mutate;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// What ONE build's own test reports say (MU3: the report directories are cleared before each launch and a launch is refused while any
/// report remains, so a stale or torn report cannot reach another build's verdict).
/// Marked guess: S4's report scan replaces the production adapter once it lands.
public interface Reports {
    /// Removes every report left in the workspace; a failure (or a report that still remains) refuses the launch.
    Result<Unit> clear();
    /// The build's own reports, read; a report that does not parse is a failure of THIS build's read.
    Result<OwnRun> collect(int exitCode);
}

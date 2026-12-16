package org.pragmatica.temper.v2.protocol.spec;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;


/// The one text of a refusal for a workspace file that does not lie in the workspace (#406): a path that is absolute or climbs out with `..`, a file that is itself a symlink, a directory on the way that is a symlink leading out.
/// The agent's `WorkspaceFiles` gives it as the reason of `REFUSED(preflight-undecided)` (`<out>/refused`, then the sealed cause), and the CLI's `GitSources` gives the same text at submit for the file it can see is a link, so the two ends
/// never disagree on what they refuse nor in what words. Neither depends on the other; both depend on the protocol, which is why the text sits here.
public sealed interface WorkspaceConfinement {
    Fn1<Cause, String> OUTSIDE = Causes.forOneValue("A workspace file must lie in the workspace: %s");

    record unused() implements WorkspaceConfinement {}
}

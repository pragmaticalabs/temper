package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.agent.source.SourceError;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.record.LostReason;
import org.pragmatica.temper.v2.protocol.spec.RefusalReason;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;


/// The ONE table (C-SSTART-B2-SOURCE) of how a source that cannot be prepared ends its ticket, which never starts a unit. A failure the source itself
/// decides (the bundle is too large, is not the named one, is damaged, ends on another commit than the submit named, does not make the submitted tree, or holds no regular file at the path a script ticket names) is the
/// same on every host and every try: the ticket is sealed terminal, `refused` (the reason is `agent-failed`, the only reason that names the agent's own step: no
/// new wire value), and it is not run again. A failure the host or the controller decides (the bundle could not be fetched, git or the filesystem failed, the mirror
/// lacks the base even after a fetch) may pass: the ticket is sealed `LOST(start-failed)`, which the controller counts as the infrastructure's and can run again.
/// A script path the commit holds no regular file at (`ScriptFile.Unusable`, #550) is of the first class though it is no `SourceError`: the protocol names it, for the CLI and the agent alike.
/// An accept that states no spec, or one whose stored command line the agent refuses, is the first class too (no try can change the file); one that names no bundle is a sha source, prepared by a fetch of the commit, and its failures are the second class. Any other cause that is not a `SourceError` (the preparation expired, or its thread failed) says nothing against the source: it reads as the second class.
public sealed interface PrepareExits {
    Exit TERMINAL = Exit.Refused.refused(RefusalReason.AGENT_FAILED);
    Exit RERUNNABLE = Exit.Lost.lost(LostReason.START_FAILED);

    static Exit exitOf(Cause cause) {
        return switch (cause) {
            case SourceError source -> ofSource(source);
            case UnitError.NoSpec _, UnitError.CommandRefused _, ScriptFile.Unusable _ -> TERMINAL;
            default -> RERUNNABLE;
        };
    }

    private static Exit ofSource(SourceError source) {
        return switch (source) {
            case SourceError.HashMismatch _, SourceError.TooLarge _, SourceError.BadHead _, SourceError.HeadMismatch _, SourceError.Unverifiable _, SourceError.WorkspaceWrong _ -> TERMINAL;
            case SourceError.NotFetched _, SourceError.NotMade _, SourceError.BaseMissing _ -> RERUNNABLE;
        };
    }

    record unused() implements PrepareExits {}
}

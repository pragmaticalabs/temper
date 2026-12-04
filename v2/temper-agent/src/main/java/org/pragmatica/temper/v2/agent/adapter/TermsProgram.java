package org.pragmatica.temper.v2.agent.adapter;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.agent.seam.HostFiles;


/// STUB (red commit).
public record TermsProgram(CommandRunner runner, HostFiles files, String workspace) implements TermsSource {
    public static TermsProgram termsProgram(CommandRunner runner, HostFiles files, String workspace) {
        return new TermsProgram(runner, files, workspace);
    }

    @Override
    public Result<AgentTerms> read() {
        return Causes.cause("stub").result();
    }
}

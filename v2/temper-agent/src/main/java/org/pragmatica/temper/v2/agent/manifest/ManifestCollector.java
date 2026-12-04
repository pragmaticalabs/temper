package org.pragmatica.temper.v2.agent.manifest;

import java.nio.file.Path;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;


/// The expected set of a run (WP3): the effective POM of the workspace, probed through the command seam, and the test classes
/// compiled in it, handed to [ManifestRules].
public record ManifestCollector(CommandRunner runner) {
    public static ManifestCollector manifestCollector(CommandRunner runner) {
        return new ManifestCollector(runner);
    }

    public Result<ManifestOutcome> expected(Path workspace, ManifestSpec spec) {
        return Causes.cause("manifest collector not written").result();
    }
}

package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// A fixture repository for the submit tests (#451: submit asks the repository whether the submitted sha holds the definitions): committed with real git, configured quiet so no
/// background git (maintenance, gc --auto) runs in it (#288, `FixtureGitQuietTest`), run without the inherited `GIT_*` variables.
public final class FixtureRepo {
    private FixtureRepo() {}

    /// Everything under `in` committed (the repository is created on first use); the full sha of the commit.
    public static String commitAll(Path in, String message) throws IOException, InterruptedException {
        if (!Files.isDirectory(in.resolve(".git"))) {
            git(in, "init", "-q", "-b", "main");
        }

        git(in, "add", "-A");
        git(in, "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "commit", "-q", "--allow-empty", "-m", message);

        return git(in, "rev-parse", "HEAD").strip();
    }

    public static String git(Path in, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", in.toString(), "-c", "gc.auto=0", "-c", "maintenance.auto=false", "-c", "gc.autoDetach=false"));

        command.addAll(List.of(args));

        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();
        return output;
    }
}

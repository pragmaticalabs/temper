package org.pragmatica.temper.v2.cli.adapter;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.github.GitHubError;

/// The one place `gh` is run. STUB (red commit): runs nothing.
public record GhProcess(Duration timeout, Map<String, String> environment) {
    public static GhProcess ghProcess(Duration timeout, Map<String, String> environment) {
        return new GhProcess(timeout, environment);
    }

    public Result<String> run(String call, List<String> args) {
        return GitHubError.NotRunnable.notRunnable(call, "not implemented").result();
    }
}

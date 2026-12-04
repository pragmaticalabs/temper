package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.github.CheckRun;
import org.pragmatica.temper.v2.cli.github.GitHub;
import org.pragmatica.temper.v2.cli.github.GitHubError;
import org.pragmatica.temper.v2.cli.github.PullView;

/// The port over `gh`. STUB (red commit): every call fails.
public record GhGitHub(String repo, GhProcess gh) implements GitHub {
    public static GhGitHub ghGitHub(String repo, GhProcess gh) {
        return new GhGitHub(repo, gh);
    }

    @Override
    public Result<PullView> pull(long pr) {
        return stub();
    }

    @Override
    public Result<List<String>> requiredChecks(String base) {
        return stub();
    }

    @Override
    public Result<List<CheckRun>> checkRuns(String sha) {
        return stub();
    }

    @Override
    public Result<Unit> ready(String nodeId) {
        return stub();
    }

    @Override
    public Result<Unit> enqueue(String nodeId, String expectedHeadOid) {
        return stub();
    }

    private static <T> Result<T> stub() {
        return GitHubError.Unreadable.unreadable("stub", "not implemented").result();
    }
}

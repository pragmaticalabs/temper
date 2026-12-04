package org.pragmatica.temper.v2.cli.github;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;

/// What the CLI reads from and writes to one GitHub repository (D:1335-1340, GT1). Every call is its own read at its own time;
/// a failed call is a typed `GitHubError`, never an empty answer. The repository is the adapter's, not an argument (G4: one repo).
public interface GitHub {
    Result<PullView> pull(long pr);

    /// The context names the base branch's rulesets require. An empty list is a successful, empty read: `RequiredChecks.judged` refuses it.
    Result<List<String>> requiredChecks(String base);

    /// The check runs of exactly this commit (never the branch head the sha used to be).
    Result<List<CheckRun>> checkRuns(String sha);

    /// Marks a draft pull request ready for review.
    Result<Unit> ready(String nodeId);

    /// Adds the pull request to the merge queue, pinned: GitHub refuses it when the head is no longer `expectedHeadOid`.
    Result<Unit> enqueue(String nodeId, String expectedHeadOid);
}

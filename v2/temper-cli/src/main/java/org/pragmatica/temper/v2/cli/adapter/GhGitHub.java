package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.github.CheckRun;
import org.pragmatica.temper.v2.cli.github.GitHub;
import org.pragmatica.temper.v2.cli.github.PullView;


/// The port over the owner's `gh` login (D:1345-1346, GT1), for one repository. Reads are `gh api` GETs and one GraphQL query; the two
/// writes are GraphQL mutations. The enqueue always carries `expectedHeadOid`: GitHub, not this CLI, refuses a head that moved.
public record GhGitHub(String repo, GhProcess gh) implements GitHub {
    private static final String PULL_QUERY = "query($owner:String!,$name:String!,$number:Int!){repository(owner:$owner,name:$name){"
                                           + "pullRequest(number:$number){id state baseRefName headRefOid isDraft mergedAt mergeQueueEntry{position}}}}";

    private static final String READY_MUTATION = "mutation($id:ID!){markPullRequestReadyForReview(input:{pullRequestId:$id}){pullRequest{isDraft}}}";

    private static final String ENQUEUE_MUTATION = "mutation($id:ID!,$oid:GitObjectID!){enqueuePullRequest("
                                                 + "input:{pullRequestId:$id,expectedHeadOid:$oid}){mergeQueueEntry{position state}}}";

    public static GhGitHub ghGitHub(String repo, GhProcess gh) {
        return new GhGitHub(repo, gh);
    }

    @Override
    public Result<PullView> pull(long pr) {
        var call = "pull #" + pr;
        var owner = repo.substring(0, repo.indexOf('/'));
        var name = repo.substring(repo.indexOf('/') + 1);

        return gh.run(call,
                      List.of("api",
                              "graphql",
                              "-f",
                              "query=" + PULL_QUERY,
                              "-f",
                              "owner=" + owner,
                              "-f",
                              "name=" + name,
                              "-F",
                              "number=" + pr))
                 .flatMap(json -> GhWire.pull(call, json));
    }

    @Override
    public Result<List<String>> requiredChecks(String base) {
        var call = "required checks of " + base;

        return gh.run(call,
                      List.of("api", "repos/" + repo + "/rules/branches/" + base))
                 .flatMap(json -> GhWire.requiredChecks(call, json));
    }

    @Override
    public Result<List<CheckRun>> checkRuns(String sha) {
        var call = "check runs at " + sha;

        return gh.run(call,
                      List.of("api", "repos/" + repo + "/commits/" + sha + "/check-runs?per_page=100"))
                 .flatMap(json -> GhWire.checkRuns(call, json));
    }

    @Override
    public Result<Unit> ready(String nodeId) {
        var call = "mark ready " + nodeId;

        return gh.run(call,
                      List.of("api", "graphql", "-f", "query=" + READY_MUTATION, "-f", "id=" + nodeId))
                 .flatMap(json -> GhWire.readied(call, json));
    }

    @Override
    public Result<Unit> enqueue(String nodeId, String expectedHeadOid) {
        var call = "enqueue " + nodeId + " at " + expectedHeadOid;

        return gh.run(call,
                      List.of("api",
                              "graphql",
                              "-f",
                              "query=" + ENQUEUE_MUTATION,
                              "-f",
                              "id=" + nodeId,
                              "-f",
                              "oid=" + expectedHeadOid))
                 .flatMap(json -> GhWire.queued(call, json));
    }
}

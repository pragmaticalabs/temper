package org.pragmatica.temper.v2.cli.adapter;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.github.CheckRun;
import org.pragmatica.temper.v2.cli.github.GitHubError;
import org.pragmatica.temper.v2.cli.github.PullState;
import org.pragmatica.temper.v2.cli.github.PullView;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;


/// What `gh` prints, read strictly: REST answers (snake_case) as typed records, GraphQL answers (camelCase) by path. A missing or
/// mistyped field is `GitHubError.Unreadable`, never a default: a defaulted `isDraft` or an empty run list would read as an answer.
public sealed interface GhWire {
    JsonMapper REST = JsonMapper.jsonMapper()
                                .withPragmaticaTypes()
                                .configure(builder -> builder.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                                                             .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))
                                .build();

    JsonMapper GRAPHQL = JsonMapper.jsonMapper()
                                   .withPragmaticaTypes()
                                   .configure(builder -> builder.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES))
                                   .build();

    record Rule(String type, RuleParameters parameters) {}

    record RuleParameters(List<Context> requiredStatusChecks) {}

    record Context(String context) {}

    record Runs(Integer totalCount, List<Run> checkRuns) {}

    record Run(String name, String status, String conclusion, String startedAt, String completedAt) {}

    static Result<List<String>> requiredChecks(String call, String json) {
        return REST.readString(json, Rule[].class)
                   .mapError(cause -> unreadable(call,
                                                 cause.message()))
                   .map(GhWire::contexts);
    }

    private static List<String> contexts(Rule[] rules) {
        return Arrays.stream(rules)
                     .filter(rule -> "required_status_checks".equals(rule.type()))
                     .filter(rule -> rule.parameters() != null && rule.parameters()
                                                                      .requiredStatusChecks() != null)
                     .flatMap(rule -> rule.parameters()
                                          .requiredStatusChecks()
                                          .stream())
                     .map(Context::context)
                     .filter(Objects::nonNull)
                     .distinct()
                     .toList();
    }

    static Result<List<CheckRun>> checkRuns(String call, String json) {
        return REST.readString(json, Runs.class)
                   .mapError(cause -> unreadable(call,
                                                 cause.message()))
                   .flatMap(runs -> whole(call, runs))
                   .flatMap(runs -> Result.allOf(runs.checkRuns().stream().map(run -> checkRun(call, run)).toList()));
    }

    private static Result<Runs> whole(String call, Runs runs) {
        return runs.totalCount() == null || runs.checkRuns() == null
               ? unreadable(call, "no total_count or check_runs").result()
               : partial(call, runs);
    }

    private static Result<Runs> partial(String call, Runs runs) {
        var got = runs.checkRuns().size();

        return runs.totalCount() > got
               ? unreadable(call, "a partial read: " + got + " of " + runs.totalCount() + " check runs").result()
               : Result.success(runs);
    }

    private static Result<CheckRun> checkRun(String call, Run run) {
        return run.name() == null || run.status() == null
               ? unreadable(call, "a check run without name or status").result()
               : Result.all(instant(call,
                                    Option.option(run.startedAt())),
                            instant(call,
                                    Option.option(run.completedAt())))
                       .map((started, completed) -> CheckRun.checkRun(run.name(),
                                                                      run.status(),
                                                                      Option.option(run.conclusion()),
                                                                      started,
                                                                      completed));
    }

    private static Result<Option<UtcInstant>> instant(String call, Option<String> text) {
        return text.fold(() -> Result.success(Option.<UtcInstant> none()),
                         value -> UtcInstant.utcInstant(value)
                                            .mapError(cause -> unreadable(call,
                                                                          cause.message()))
                                            .map(Option::some));
    }

    static Result<PullView> pull(String call, String json) {
        return GRAPHQL.readTree(json)
                      .mapError(cause -> unreadable(call,
                                                    cause.message()))
                      .flatMap(root -> pullFrom(call,
                                                root.path("data").path("repository").path("pullRequest")));
    }

    private static Result<PullView> pullFrom(String call, JsonNode pr) {
        return ! pr.isObject()
               ? unreadable(call, "no pullRequest object in the answer").result()
               : Result.all(text(call, pr, "id"),
                            text(call, pr, "state").flatMap(state -> pullState(call, state)),
                            text(call, pr, "baseRefName"),
                            text(call, pr, "headRefOid"),
                            flag(call, pr, "isDraft"),
                            mergedAt(call, pr))
                       .map((id, state, base, head, draft, merged) -> PullView.pullView(id,
                                                                                        state,
                                                                                        base,
                                                                                        head,
                                                                                        draft,
                                                                                        merged,
                                                                                        pr.path("mergeQueueEntry")
                                                                                          .isObject()));
    }

    private static Result<PullState> pullState(String call, String state) {
        return Result.lift(e -> unreadable(call, "unknown pull request state " + state),
                           () -> PullState.valueOf(state));
    }

    private static Result<Option<UtcInstant>> mergedAt(String call, JsonNode pr) {
        return pr.path("mergedAt")
                 .isNull()
               ? Result.success(Option.none())
               : text(call, pr, "mergedAt").flatMap(text -> instant(call, Option.some(text)));
    }

    /// The enqueue answered with a merge-queue entry: GitHub refuses with `errors` and `gh` exits non-zero, but a body without the entry is no success.
    static Result<Unit> queued(String call, String json) {
        return GRAPHQL.readTree(json)
                      .mapError(cause -> unreadable(call,
                                                    cause.message()))
                      .filter(unreadable(call, "no merge queue entry in the answer"),
                              root -> root.path("data")
                                          .path("enqueuePullRequest")
                                          .path("mergeQueueEntry")
                                          .isObject())
                      .map(_ -> Unit.unit());
    }

    /// The mark-ready answered with the pull request no longer a draft.
    static Result<Unit> readied(String call, String json) {
        return GRAPHQL.readTree(json)
                      .mapError(cause -> unreadable(call,
                                                    cause.message()))
                      .flatMap(root -> flag(call,
                                            root.path("data").path("markPullRequestReadyForReview").path("pullRequest"),
                                            "isDraft"))
                      .filter(unreadable(call, "the pull request is still a draft"),
                              draft -> !draft)
                      .map(_ -> Unit.unit());
    }

    private static Result<String> text(String call, JsonNode node, String field) {
        var value = node.path(field);

        return value.isValueNode() && !value.isNull()
               ? Result.success(value.asText())
               : unreadable(call, "no " + field + " in the answer").result();
    }

    private static Result<Boolean> flag(String call, JsonNode node, String field) {
        var value = node.path(field);

        return value.isBoolean()
               ? Result.success(value.asBoolean())
               : unreadable(call, "no boolean " + field + " in the answer").result();
    }

    private static GitHubError.Unreadable unreadable(String call, String detail) {
        return GitHubError.Unreadable.unreadable(call, detail);
    }

    record unused() implements GhWire {}
}

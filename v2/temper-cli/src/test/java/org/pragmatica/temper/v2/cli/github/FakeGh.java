package org.pragmatica.temper.v2.cli.github;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/// A model of GitHub behind a `gh` executable (G11): the test's shim `exec`s this main, the state is a directory ($FAKE_GH_STATE).
/// It parses what `gh api` is given, so the argv and the GraphQL text of the adapter are inside the test's reach. Modelled:
/// one PR (head, draft, queue), the base rulesets' required checks, check runs per commit, `enqueuePullRequest` refusing
/// when `expectedHeadOid` is not the current head (and enqueueing the CURRENT head when no oid is given), a draft refused for the
/// queue, a scripted head move after the k-th pull read, and a GraphQL pull read that answers only the fields its query selects.
public final class FakeGh {
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{40}");

    private final Path dir;
    private final Properties state = new Properties();

    private FakeGh(Path dir) throws IOException {
        this.dir = dir;
        try (var in = Files.newBufferedReader(dir.resolve("state.properties"))) {
            state.load(in);
        }
    }

    public static void main(String[] args) throws Exception {
        var fake = new FakeGh(Path.of(System.getenv("FAKE_GH_STATE")));
        fake.log(args);
        System.exit(fake.serve(args));
    }

    private int serve(String[] args) throws Exception {
        return switch (state.getProperty("mode", "ok")) {
            case "fail" -> fail("gh: fake failure (HTTP 502)", "");
            case "garbage" -> out("<html>not json</html>");
            case "hang" -> { Thread.sleep(60_000); yield 0; }
            default -> api(args);
        };
    }

    private int api(String[] args) throws Exception {
        String endpoint = null;
        Map<String, String> fields = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("-f") || args[i].equals("-F")) {
                var kv = args[++i];
                fields.put(kv.substring(0, kv.indexOf('=')), kv.substring(kv.indexOf('=') + 1));
            } else if (endpoint == null) {
                endpoint = args[i];
            }
        }
        if (!args[0].equals("api") || endpoint == null) {
            return fail("gh: unsupported fake call", "");
        }
        var repo = state.getProperty("repo");
        if (endpoint.equals("graphql")) {
            return graphql(fields, repo);
        }
        var rules = "repos/" + repo + "/rules/branches/";
        var commits = "repos/" + repo + "/commits/";
        if (endpoint.startsWith(rules)) {
            return out(rulesJson(endpoint.substring(rules.length())));
        }
        if (endpoint.startsWith(commits) && endpoint.endsWith("/check-runs?per_page=100")) {
            return out(runsJson(endpoint.substring(commits.length(), endpoint.length() - "/check-runs?per_page=100".length())));
        }
        return fail("gh: Not Found (HTTP 404)", "{\"message\":\"Not Found\"}");
    }

    private int graphql(Map<String, String> f, String repo) throws IOException {
        var q = f.getOrDefault("query", "");
        if (q.contains("enqueuePullRequest")) {
            return enqueue(f.get("id"), f.get("oid"));
        }
        if (q.contains("markPullRequestReadyForReview")) {
            if (!state.getProperty("node_id").equals(f.get("id"))) {
                return graphqlError("Could not resolve to a node with the global id of '" + f.get("id") + "'");
            }
            state.setProperty("draft", "false");
            save();
            return out("{\"data\":{\"markPullRequestReadyForReview\":{\"pullRequest\":{\"isDraft\":false}}}}");
        }
        if (!(repo.equals(f.get("owner") + "/" + f.get("name")))) {
            return graphqlError("Could not resolve to a Repository with the name '" + f.get("owner") + "/" + f.get("name") + "'.");
        }
        if (!state.getProperty("pr").equals(f.get("number"))) {
            return graphqlError("Could not resolve to a PullRequest with the number of " + f.get("number") + ".");
        }
        var answer = pullJson(q);
        var reads = Integer.parseInt(state.getProperty("pull_reads", "0")) + 1;
        state.setProperty("pull_reads", Integer.toString(reads));
        if (String.valueOf(reads).equals(state.getProperty("move_head_after"))) {
            state.setProperty("head", state.getProperty("move_head_to"));
        }
        save();
        return out(answer);
    }

    private String pullJson(String q) {
        var sel = new ArrayList<String>();
        if (Pattern.compile("(^|[^A-Za-z$])id([^A-Za-z]|$)").matcher(q).find()) sel.add(kv("id", state.getProperty("node_id")));
        if (Pattern.compile("\\bstate\\b").matcher(q).find()) sel.add(kv("state", state.getProperty("state")));
        if (q.contains("baseRefName")) sel.add(kv("baseRefName", state.getProperty("base")));
        if (q.contains("headRefOid")) sel.add(kv("headRefOid", state.getProperty("head")));
        if (q.contains("isDraft")) sel.add("\"isDraft\":" + state.getProperty("draft"));
        if (q.contains("mergedAt")) {
            var merged = state.getProperty("merged_at", "");
            sel.add("\"mergedAt\":" + (merged.isEmpty() ? "null" : "\"" + merged + "\""));
        }
        if (q.contains("mergeQueueEntry")) {
            sel.add("\"mergeQueueEntry\":" + (state.getProperty("queued_oid", "").isEmpty() ? "null" : "{\"position\":1}"));
        }
        return "{\"data\":{\"repository\":{\"pullRequest\":{" + String.join(",", sel) + "}}}}";
    }

    private int enqueue(String id, String oid) throws IOException {
        if (!state.getProperty("node_id").equals(id)) {
            return graphqlError("Could not resolve to a node with the global id of '" + id + "'");
        }
        var head = state.getProperty("head");
        if (oid != null && !oid.equals(head)) {
            return graphqlError("Head branch was modified. Review and try the merge again.");
        }
        if (state.getProperty("draft").equals("true")) {
            return graphqlError("Pull request is in draft state");
        }
        state.setProperty("queued_oid", head);
        save();
        return out("{\"data\":{\"enqueuePullRequest\":{\"mergeQueueEntry\":{\"position\":1,\"state\":\"QUEUED\"}}}}");
    }

    private String rulesJson(String base) {
        var contexts = state.getProperty("rules." + base, "");
        var checks = new ArrayList<String>();
        for (var c : contexts.split(",")) {
            if (!c.isEmpty()) checks.add("{\"context\":\"" + c + "\",\"integration_id\":15368}");
        }
        var rules = new ArrayList<String>();
        rules.add("{\"type\":\"deletion\",\"ruleset_source_type\":\"Repository\",\"ruleset_id\":1}");
        rules.add("{\"type\":\"pull_request\",\"parameters\":{\"required_approving_review_count\":0},\"ruleset_id\":1}");
        if (!checks.isEmpty()) {
            rules.add("{\"type\":\"required_status_checks\",\"parameters\":{\"strict_required_status_checks_policy\":false,\"required_status_checks\":["
                      + String.join(",", checks) + "]},\"ruleset_source_type\":\"Repository\",\"ruleset_id\":2}");
        }
        return "[" + String.join(",", rules) + "]";
    }

    private String runsJson(String ref) throws IOException {
        var sha = SHA.matcher(ref).matches() ? ref : state.getProperty("head");
        var file = dir.resolve("runs").resolve(sha + ".tsv");
        var runs = new ArrayList<String>();
        if (Files.exists(file)) {
            long id = 1;
            for (var line : Files.readAllLines(file)) {
                var c = line.split("\t", -1);
                runs.add("{\"id\":" + id++ + ",\"name\":\"" + c[0] + "\",\"head_sha\":\"" + sha + "\",\"status\":\"" + c[1] + "\",\"conclusion\":" + nullable(c[2])
                         + ",\"started_at\":" + nullable(c[3]) + ",\"completed_at\":" + nullable(c[4]) + ",\"app\":{\"slug\":\"github-actions\"}}");
            }
        }
        return "{\"total_count\":" + runs.size() + ",\"check_runs\":[" + String.join(",", runs) + "]}";
    }

    private static String nullable(String v) {
        return v.equals("-") ? "null" : "\"" + v + "\"";
    }

    private static String kv(String k, String v) {
        return "\"" + k + "\":\"" + v + "\"";
    }

    private int graphqlError(String message) {
        System.out.println("{\"errors\":[{\"message\":\"" + message + "\"}],\"data\":null}");
        System.err.println("gh: " + message);
        return 1;
    }

    private static int out(String json) {
        System.out.println(json);
        return 0;
    }

    private static int fail(String stderr, String stdout) {
        System.err.println(stderr);
        if (!stdout.isEmpty()) System.out.println(stdout);
        return 1;
    }

    private void save() throws IOException {
        try (var w = Files.newBufferedWriter(dir.resolve("state.properties"))) {
            state.store(w, null);
        }
    }

    private void log(String[] args) throws IOException {
        Files.writeString(dir.resolve("calls.log"), String.join(" ", List.of(args)) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}

package org.pragmatica.temper.v2.ops.release;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.ops.HermeticProcess;

/// `ops/v2/release/temper-release` (C-RELEASE-R1) against fakes: never the network. The script runs from a fixture git checkout `src` that holds
/// copies of the real release scripts, the real temper-terms, the committed smoke terms and the Terra pin (so the bundle the script ships is a real
/// git bundle of a real commit). `gh` answers from files under `gh/` (`list.json` or `list.<n>.json`, `view-<id>.json` or `view-<id>.<n>.json`: the
/// n-th call; the highest n repeats). `ssh` drops its options and host and runs the command with bash in `remote/` as HOME (what a real
/// remote shell does). `mvn` is a fake at the path the remote script runs (`remote/tools/maven/bin/mvn`) that lays out the release outputs the real
/// build makes, shaped by `FAKE_MVN_MODE`; `java -jar X --version` prints the `version` line of the fake jar X. Every fake appends its argv to `trace`.
final class ReleaseFixture {
    static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    static final Path TERMS = Path.of("..", "temper-terms", "src", "main", "python", "temper-terms").toAbsolutePath().normalize();
    static final Path PIN = Path.of("..", "ci", "terra-pin").toAbsolutePath().normalize();
    static final Path RESOURCES = Path.of("src", "test", "resources", "release").toAbsolutePath().normalize();
    static final String REPO = "pragmaticalabs/temper";
    static final String OTHER = "1111111111111111111111111111111111111111";
    static final List<String> SHARDS = List.of("v2-ops (1/5)", "v2-ops (2/5)", "v2-ops (3/5)", "v2-ops (4/5)", "v2-ops (5/5)");
    static final List<String> REQUIRED = Stream.concat(Stream.concat(Stream.of("v1-frozen", "v2"), SHARDS.stream()), Stream.of("v2-ops-sum", "ci-ok")).toList();

    record Out(int rc, String out) {}

    final Path work;
    final Path src;
    final Path gh;
    final Path remote;
    final Path bin;
    final Path trace;
    final String sha;
    String mvnMode = "good";

    ReleaseFixture(Path work) throws Exception {
        this.work = work;
        this.src = Files.createDirectories(work.resolve("src"));
        this.gh = Files.createDirectories(work.resolve("gh"));
        this.remote = Files.createDirectories(work.resolve("remote"));
        this.bin = Files.createDirectories(work.resolve("bin"));
        this.trace = work.resolve("trace");
        Files.writeString(trace, "");
        copy(OPS.resolve("release/temper-release"), "ops/v2/release/temper-release");
        copy(OPS.resolve("release/release-remote"), "ops/v2/release/release-remote");
        copy(OPS.resolve("release/smoke-terms.toml"), "ops/v2/release/smoke-terms.toml");
        copy(TERMS, "v2/temper-terms/src/main/python/temper-terms");
        copy(PIN, "v2/ci/terra-pin");
        git("init", "-q", "-b", "main");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        git("add", "-A");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "fixture");
        this.sha = git("rev-parse", "HEAD").out().trim();
        Files.createDirectories(remote.resolve("work/terra-" + Files.readString(PIN).trim().substring(0, 12)));
        tool(remote.resolve("tools/maven/bin/mvn"), MVN);
        tool(bin.resolve("gh"), GH);
        tool(bin.resolve("ssh"), SSH);
        tool(bin.resolve("java"), JAVA);
    }

    private void copy(Path from, String to) throws IOException {
        var target = src.resolve(to);

        Files.createDirectories(target.getParent());
        Files.copy(from, target);
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString(Files.isExecutable(from) ? "rwxr-xr-x" : "rw-r--r--"));
    }

    private static void tool(Path path, String body) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, body);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    Out git(String... args) throws Exception {
        var command = new ArrayList<>(List.of("git", "-C", src.toString()));

        command.addAll(List.of(args));
        return exec(command, Map.of());
    }

    /// A new commit on the fixture's main: the TIP moved.
    String moveTip() throws Exception {
        Files.writeString(src.resolve("moved.txt"), "moved\n");
        git("add", "moved.txt");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "moved");
        return git("rev-parse", "HEAD").out().trim();
    }

    // ---- gh answers ------------------------------------------------------------------------------------------------------------------------

    static String run(long id, String sha, String event, String branch, String status, String conclusion) {
        return "{\"attempt\":1,\"conclusion\":\"" + conclusion + "\",\"databaseId\":" + id + ",\"event\":\"" + event + "\",\"headBranch\":\"" + branch
               + "\",\"headSha\":\"" + sha + "\",\"status\":\"" + status + "\"}";
    }

    static String job(String name, String status, String conclusion, int steps) {
        var step = "{\"conclusion\":\"" + conclusion + "\",\"name\":\"Run\",\"number\":1,\"status\":\"" + status + "\"}";

        return "{\"conclusion\":\"" + conclusion + "\",\"databaseId\":1,\"name\":\"" + name + "\",\"status\":\"" + status + "\",\"steps\":["
               + String.join(",", java.util.Collections.nCopies(steps, step)) + "]}";
    }

    static String green(String name) {
        return job(name, "completed", "success", 3);
    }

    /// A run view: the run's own fields and the given jobs.
    static String view(long id, String sha, String event, String branch, String status, String conclusion, List<String> jobs) {
        var head = run(id, sha, event, branch, status, conclusion);

        return head.substring(0, head.length() - 1) + ",\"jobs\":[" + String.join(",", jobs) + "]}";
    }

    /// Every required job green, with the given replacements by name.
    static List<String> jobs(Map<String, String> replaced) {
        return REQUIRED.stream().map(name -> replaced.getOrDefault(name, green(name))).toList();
    }

    void list(String... runs) throws IOException {
        Files.writeString(gh.resolve("list.json"), "[" + String.join(",", runs) + "]");
    }

    void listAt(int call, String... runs) throws IOException {
        Files.writeString(gh.resolve("list." + call + ".json"), "[" + String.join(",", runs) + "]");
    }

    void view(long id, String body) throws IOException {
        Files.writeString(gh.resolve("view-" + id + ".json"), body);
    }

    void viewAt(long id, int call, String body) throws IOException {
        Files.writeString(gh.resolve("view-" + id + "." + call + ".json"), body);
    }

    /// The green push run at this fixture's commit, as id 7.
    void greenAtSha() throws IOException {
        list(run(7, sha, "push", "main", "completed", "success"));
        view(7, view(7, sha, "push", "main", "completed", "success", jobs(Map.of())));
    }

    /// A script `gh/on-view` runs (once, before answering) at the first `gh run view`.
    void onView(String script) throws IOException {
        tool(gh.resolve("on-view"), "#!/bin/bash\n" + script + "\n");
    }

    // ---- runs ------------------------------------------------------------------------------------------------------------------------------

    Out release(String... args) throws Exception {
        var command = new ArrayList<>(List.of(src.resolve("ops/v2/release/temper-release").toString()));

        command.addAll(List.of(args));
        return exec(command, Map.of("FAKE_GH", gh.toString(), "FAKE_REMOTE", remote.toString(), "FAKE_TRACE", trace.toString(), "FAKE_MVN_MODE", mvnMode,
                                    "PATH", bin + ":/usr/bin:/bin"));
    }

    Out releaseSha(String... more) throws Exception {
        var args = new ArrayList<>(List.of("--sha", sha, "--wait", "0", "--poll", "0"));

        args.addAll(List.of(more));
        return release(args.toArray(String[]::new));
    }

    static Out exec(List<String> command, Map<String, String> env) throws Exception {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("release-out", ".txt");

        builder.environment().put("PATH", "/usr/bin:/bin");
        builder.environment().putAll(env);
        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());

        var process = builder.start();

        if (!process.waitFor(100, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("timed out: " + command);
        }

        var text = Files.readString(out);

        Files.delete(out);
        return new Out(process.exitValue(), text);
    }

    String traceText() throws IOException {
        return Files.readString(trace);
    }

    long ghViews() throws IOException {
        return traceText().lines().filter(line -> line.startsWith("gh run view")).count();
    }

    Path released(String at) {
        return remote.resolve("work/release/" + at);
    }

    /// Everything under remote/work/release, as relative paths: what was published.
    List<String> published() throws IOException {
        var root = remote.resolve("work/release");

        if (!Files.exists(root)) {
            return List.of();
        }
        try (var all = Files.walk(root)) {
            return all.filter(p -> !p.equals(root)).map(p -> root.relativize(p).toString()).sorted().collect(Collectors.toList());
        }
    }

    // ---- the fakes -------------------------------------------------------------------------------------------------------------------------

    static final String GH = """
        #!/bin/bash
        echo "gh $*" >> "$FAKE_TRACE"
        next() { # $1 stem: the n-th call answers <stem>.<k>.json for the highest k <= n, else <stem>.json
          local n k; n=$(( $(cat "$FAKE_GH/$1.count" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$FAKE_GH/$1.count"
          for (( k = n; k > 0; k-- )); do [ -f "$FAKE_GH/$1.$k.json" ] && { cat "$FAKE_GH/$1.$k.json"; return; }; done
          [ -f "$FAKE_GH/$1.json" ] || { echo "fake gh: no answer for $1" >&2; exit 1; }
          cat "$FAKE_GH/$1.json"
        }
        case "$1 $2" in
          "run list") next list;;
          "run view")
            if [ -x "$FAKE_GH/on-view" ] && [ ! -e "$FAKE_GH/on-view.done" ]; then touch "$FAKE_GH/on-view.done"; "$FAKE_GH/on-view" >/dev/null 2>&1; fi
            next "view-$3";;
          *) echo "fake gh: unexpected $*" >&2; exit 1;;
        esac
        """;

    static final String SSH = """
        #!/bin/bash
        echo "ssh $*" >> "$FAKE_TRACE"
        while [ $# -gt 0 ]; do case "$1" in -o|-p|-i|-l) shift 2;; -*) shift;; *) break;; esac; done
        shift
        cd "$FAKE_REMOTE" && HOME="$FAKE_REMOTE" exec bash -c "$*"
        """;

    static final String JAVA = """
        #!/bin/bash
        echo "java $*" >> "$FAKE_TRACE"
        if [ "$1" = -jar ] && [ "$3" = --version ]; then
          v=$(sed -n 's/^version //p' "$2"); [ -n "$v" ] || { echo "Error: Invalid or corrupt jarfile $2" >&2; exit 1; }
          echo "$v"; exit 0
        fi
        echo "fake java: unexpected $*" >&2; exit 1
        """;

    /// The real build's outputs at the paths the release reads: the agent bundle agent-<tip>.tar (+ .sha256) with the jar the fake java runs, and
    /// temperd's release dir with RELEASE-<HEAD>.sha256 (release-sha256.sh names it by the checkout's commit). Modes: good; fail (the build is red);
    /// other-version (the jar answers another SHA); broken-jar (the jar is not runnable); broken-terms (the bundle's temper-terms fails).
    static final String MVN = """
        #!/bin/bash
        echo "mvn $*" >> "$FAKE_TRACE"
        echo "mvn-head $(git rev-parse HEAD)" >> "$FAKE_TRACE"
        tip=dev; for a in "$@"; do case "$a" in -Dtemper.tip=*) tip=${a#*=};; esac; done
        mode=${FAKE_MVN_MODE:-good}
        [ "$mode" = fail ] && { echo "[ERROR] BUILD FAILURE"; exit 1; }
        version=$tip; [ "$mode" = other-version ] && version=2222222222222222222222222222222222222222
        a=v2/temper-agent/target; mkdir -p "$a/b"
        if [ "$mode" = broken-jar ]; then printf 'PK\\003\\004 truncated\\n' > "$a/b/agent.jar"; else printf 'version %s\\n' "$version" > "$a/b/agent.jar"; fi
        printf '#!/bin/sh\\nexec java -jar agent.jar\\n' > "$a/b/job.sh"
        cp v2/temper-terms/src/main/python/temper-terms "$a/b/temper-terms"
        [ "$mode" = broken-terms ] && printf '#!/usr/bin/python3 -I\\nimport sys\\nsys.exit(83)\\n' > "$a/b/temper-terms"
        chmod 755 "$a/b/job.sh" "$a/b/temper-terms"
        tar -c -f "$a/agent-$tip.tar" -C "$a/b" agent.jar job.sh temper-terms
        (cd "$a" && sha256sum "agent-$tip.tar" > "agent-$tip.tar.sha256")
        r=v2/temperd/target/release; mkdir -p "$r"; printf 'PK-terra\\n' > "$r/temperd-terra.zip"
        (cd "$r" && sha256sum temperd-terra.zip > "RELEASE-$(git rev-parse HEAD).sha256")
        echo "[INFO] BUILD SUCCESS"
        """;

    static String resource(String name) throws IOException {
        return Files.readString(RESOURCES.resolve(name));
    }
}

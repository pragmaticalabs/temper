package org.pragmatica.temper.v2.agent.source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;


/// A real git repository, a bare mirror, a bundle of the commit and a stub `mvn` that records what it was called with; job.sh runs
/// from the module's source tree under `bash` (G6).
final class JobFixture {
    /// The exit [#phaseWithin] reports for a job it had to kill.
    static final int TIMED_OUT = -1;
    static final Path JOB = Path.of("src/main/sh/job.sh").toAbsolutePath();

    final Path root;
    final Path base;
    final Path mirror;
    final Path bundle;
    final Path bin;
    final Path calls;
    final Path out;
    final Path ws;
    final Path tail;
    final String sha;

    JobFixture(Path root, Map<String, String> files) throws IOException {
        this.root = root;
        base = root.resolve("base");
        mirror = root.resolve("mirror.git");
        bundle = root.resolve("src.bundle");
        bin = root.resolve("bin");
        calls = root.resolve("calls");
        out = root.resolve("out");
        ws = root.resolve("ws");
        tail = root.resolve("tail");
        Files.createDirectories(base);
        Files.createDirectories(bin);
        Files.createDirectories(tail);
        git(base, "init", "-q", "-b", "main");
        git(base, "config", "user.email", "t@example.org");
        git(base, "config", "user.name", "t");
        write(base.resolve(".gitignore"), "target/\n.m2-local/\n");
        write(base.resolve("a.txt"), "aaa\n");
        for (var file : files.entrySet()) {
            write(base.resolve(file.getKey()),
                  file.getValue());
        }

        git(base, "add", "-A");
        git(base, "commit", "-q", "-m", "c1");
        sha = git(base, "rev-parse", "HEAD").trim();
        write(bin.resolve("mvn"),
              """
            #!/usr/bin/env bash
            echo "MAVEN_ARGS=$MAVEN_ARGS ARGS=$* CWD=$(pwd)" >> "$STUB_CALLS"
            for a in "$@"; do case $a in -Doutput=*) o=${a#-Doutput=}; [ "${STUB_POM_FAIL:-0}" = 1 ] && exit 3; mkdir -p "$(dirname "$o")"; echo "<projects/>" > "$o";; esac; done
            [ -n "${STUB_LOG:-}" ] && printf '%s\\n' "$STUB_LOG"
            [ -n "${STUB_LOG_FILE:-}" ] && cat "$STUB_LOG_FILE"
            [ -n "${STUB_FAIL_ON:-}" ] && case " $* " in *" $STUB_FAIL_ON "*) echo "stub mvn: failing on $STUB_FAIL_ON"; exit 1;; esac
            if [ -n "${STUB_REPORT_ON:-}" ]; then case " $* " in *" $STUB_REPORT_ON "*) mkdir -p target/surefire-reports; echo '<testsuite name="b.B" tests="1"><testcase name="a" classname="b.B"/></testsuite>' > target/surefire-reports/TEST-b.B.xml; sleep 0.1;; esac; fi
            [ "${STUB_TOUCH_TRACKED:-0}" = 1 ] && echo x >> a.txt
            [ -n "${STUB_TAIL_WRITE:-}" ] && { touch "$STUB_TAIL_WRITE/x" || exit 7; }
            if [ -n "${STUB_REPORT_FAIL_RUN:-}" ]; then
              n=$(wc -l < "$STUB_CALLS" | tr -d ' '); d=target/surefire-reports; mkdir -p "$d"; body=
              [ "$n" = "$STUB_REPORT_FAIL_RUN" ] && body='<failure message="m" type="t">boom</failure>'
              printf '<testsuite name="p.T" tests="1"><testcase name="a" classname="p.T">%s</testcase></testsuite>\n' "$body" > "$d/TEST-p.T.xml"
            fi
            exit 0
            """);
        bin.resolve("mvn").toFile().setExecutable(true);
        write(bin.resolve("git"),
              """
            #!/usr/bin/env bash
            case " $* " in *" rev-parse HEAD "*) [ -n "${FAKE_HEAD:-}" ] && { echo "$FAKE_HEAD"; exit 0; };; esac
            exec "$REAL_GIT" "$@"
            """);
        bin.resolve("git").toFile().setExecutable(true);
    }

    JobFixture bundled() throws IOException {
        git(root, "init", "-q", "--bare", mirror.toString());
        git(base, "bundle", "create", bundle.toString(), "main");

        return this;
    }

    JobFixture mirrored() throws IOException {
        git(root, "clone", "-q", "--mirror", base.toString(), mirror.toString());

        return this;
    }

    /// The agent's two steps: `prepare`, the verdict from the facts by [SourceCheckReader] alone, and `run` only on `ok`.
    Done job(Map<String, String> env, String... extra) throws IOException, InterruptedException {
        var prepared = phase("prepare", sha, env, extra);

        if (prepared.exit() != 0) {
            return prepared;
        }

        var verdict = SourceCheckReader.read(sha, file("source-head"), file("source-dirty")).unwrap();

        return verdict == SourceOutcome.OK
               ? phase("run", sha, env, extra).seen(verdict)
               : prepared.seen(verdict);
    }

    Done job(String... extra) throws IOException, InterruptedException {
        return job(Map.of(), extra);
    }

    Done phase(String phase, String shaArg, Map<String, String> env, String... extra) throws IOException, InterruptedException {
        var process = phaseBuilder(phase, shaArg, env, extra).start();
        var output = new String(process.getInputStream().readAllBytes());

        return new Done(process.waitFor(), output, null);
    }

    /// [#phase] under a wall-clock limit (#477): past it the job and everything it spawned are killed, so a run that never ends cannot hold its host
    /// slot, and the exit is [#TIMED_OUT]. The output goes to a file, so the reading cannot outlive the limit.
    Done phaseWithin(Duration limit, String phase, String shaArg, Map<String, String> env, String... extra) throws IOException, InterruptedException {
        var log = root.resolve("phase-" + phase + ".out");
        var process = phaseBuilder(phase, shaArg, env, extra).redirectOutput(log.toFile()).start();
        var finished = process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);

        if (!finished) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor();
        }

        return new Done(finished ? process.exitValue() : TIMED_OUT, Files.readString(log), null);
    }

    private ProcessBuilder phaseBuilder(String phase, String shaArg, Map<String, String> env, String... extra) {
        var command = new ArrayList<>(List.of("bash",
                                              JOB.toString(),
                                              "--phase",
                                              phase,
                                              "--ws",
                                              ws.toString(),
                                              "--out",
                                              out.toString(),
                                              "--sha",
                                              shaArg,
                                              "--mirror",
                                              mirror.toString(),
                                              "--maven-args",
                                              MavenArgs.forWorkspace(ws.toString(), tail.toString())));

        command.addAll(List.of(extra));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().put("PATH", bin + ":" + System.getenv("PATH"));
        builder.environment().put("STUB_CALLS", calls.toString());
        builder.environment().put("REAL_GIT", "/usr/bin/git");
        builder.environment().putAll(env);

        return builder;
    }

    /// Every file job.sh left under `out`, as one text.
    String everything() throws IOException {
        try (var files = Files.walk(out)) {
            var all = new StringBuilder();

            for (var file : files.filter(Files::isRegularFile).toList()) {
                all.append(Files.readString(file));
            }

            return all.toString();
        }
    }

    String file(String name) throws IOException {
        var path = out.resolve(name);

        return Files.exists(path)
               ? Files.readString(path)
               : "";
    }

    List<String> calls() throws IOException {
        return Files.exists(calls)
               ? Files.readAllLines(calls)
               : List.of();
    }

    record Done(int exit, String output, SourceOutcome verdict) {
        Done seen(SourceOutcome outcome) {
            return new Done(exit, output, outcome);
        }
    }

    static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

    static String git(Path dir, String... args) throws IOException {
        var command = new ArrayList<String>(List.of("git",
                                                    "-C",
                                                    dir.toString(),

        // #288: no background git (maintenance, gc --auto) in a fixture repo
        "-c",
                                                    "gc.auto=0",
                                                    "-c",
                                                    "maintenance.auto=false",
                                                    "-c",
                                                    "gc.autoDetach=false"));

        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);

        builder.environment().keySet().removeIf(key -> key.startsWith("GIT_"));
        var process = builder.start();
        var text = new String(process.getInputStream().readAllBytes());

        try {
            if (process.waitFor() != 0) {
                throw new IOException("git " + String.join(" ", args) + ": " + text);
            }
        } catch (InterruptedException interrupted) {
            throw new IOException(interrupted);
        }

        return text;
    }
}

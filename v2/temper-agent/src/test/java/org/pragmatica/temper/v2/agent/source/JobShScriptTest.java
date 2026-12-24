package org.pragmatica.temper.v2.agent.source;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// #550: `job.sh --script -- <path> <arg>...` runs the file under bash in the workspace, once: the script's own exit code is the job's, whatever its number means elsewhere in job.sh, its arguments reach it unchanged,
/// and `<out>/script.log` exists exactly when the script was started (the agent reads the exit as the script's by that file, `ScriptExitIsItsOwnTest`).
class JobShScriptTest {
    private static final String FILE = "ci/run.sh";

    @TempDir
    Path root;

    private JobFixture fx;

    /// The run phase of a prepared workspace whose commit holds `script` at [#FILE], mode 100644: the agent's flags, then the file and `args`.
    private JobFixture.Done ran(String script, Map<String, String> env, String... args) throws Exception {
        prepared(Map.of(FILE, script));

        return fx.phase("run", fx.sha, env, flags(args));
    }

    private void prepared(Map<String, String> files) throws Exception {
        fx = new JobFixture(root, files).mirrored();

        var prepared = fx.phase("prepare", fx.sha, Map.of());

        assertThat(prepared.exit()).as(prepared.output()).isZero();
    }

    private static String[] flags(String... args) {
        var flags = new ArrayList<>(List.of("--runs", "1", "--script", "--", FILE));

        flags.addAll(List.of(args));

        return flags.toArray(String[]::new);
    }

    @ParameterizedTest(name = "exit {0}")
    @ValueSource(ints = {0, 1, 2, 3, 4, 6, 7, 8, 9, 12, 16, 137, 143})
    void theScriptsExitCodeIsTheJobs(int code) throws Exception {
        var done = ran("echo ran\nexit " + code + "\n", Map.of());

        assertThat(fx.file("script.log")).as(done.output()).isEqualTo("ran\n");
        assertThat(done.exit()).isEqualTo(code);
        assertThat(fx.calls()).as("no Maven step").isEmpty();
        assertThat(fx.file("trace").lines().toList()).as("the script is the only stage").endsWith("config-check", "script", "status").doesNotContain("run", "pom", "bootstrap", "mutate");
        for (var other : List.of("refused", "source-failed", "toolchain-missing", "bootstrap-exit", "maven-reported-failure", "pom-exit", "runs/1")) {
            assertThat(fx.out.resolve(other)).as("job.sh names no failure of its own").doesNotExist();
        }
    }

    @Test
    void aScriptThatDiesOfASignalEndsTheJobWithBashsCodeForIt() throws Exception {
        var done = ran("echo ran\nkill -TERM $$\nsleep 60\n", Map.of());

        assertThat(fx.file("script.log")).as(done.output()).startsWith("ran\n");
        assertThat(done.exit()).isEqualTo(143);
    }

    @Test
    void theArgumentsReachTheScriptByteForByte() throws Exception {
        var seen = root.resolve("args.seen");
        var words = new String[]{"a b", "", "$HOME", "${HOME}", "$(touch x)", "`touch x`", ";", "*", "--", "--script", "--phase", "-x", "it's", "\"q\"", "back\\slash", "two\nlines", " edge ", ""};
        var done = ran("printf '%s\\0' \"$#\" \"$0\" \"$@\" > \"$SEEN\"\n", Map.of("SEEN", seen.toString()), words);
        var expected = new ArrayList<>(List.of(Integer.toString(words.length), "./" + FILE));

        expected.addAll(Arrays.asList(words));

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(Files.readAllBytes(seen)).isEqualTo((String.join("\0", expected) + "\0").getBytes(StandardCharsets.UTF_8));
        assertThat(fx.ws.resolve("x")).as("no word was evaluated").doesNotExist();
    }

    @Test
    void aScriptWithoutArgumentsGetsNone() throws Exception {
        var done = ran("echo \"count $#\"\n", Map.of());

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("script.log")).isEqualTo("count 0\n");
    }

    @Test
    void theScriptRunsInTheWorkspaceWithBothStreamsInItsLogAndTheJobsOwnRepository() throws Exception {
        var done = ran("pwd -P\necho \"MAVEN_ARGS=$MAVEN_ARGS\" >&2\n[[ -n ${BASH_VERSION:-} ]] && echo bash\n", Map.of("MAVEN_ARGS", ""));

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("script.log")).isEqualTo(fx.ws.toRealPath() + "\nMAVEN_ARGS=" + MavenArgs.forWorkspace(fx.ws.toString(), fx.tail.toString())
                                                      + " -Daether.connector.connectTimeout=10000 -Daether.connector.requestTimeout=60000\nbash\n");
        assertThat(done.output()).as("nothing of the script's goes to the unit's own output").isEmpty();
    }

    @Test
    void aTrackedFileTheScriptChangedIsRecorded() throws Exception {
        ran("echo more >> a.txt\n", Map.of());

        assertThat(fx.file("tree-changed")).isEqualTo("true\n");
    }

    @Test
    void aTreeTheScriptLeftAloneIsRecordedAsUnchanged() throws Exception {
        ran("exit 1\n", Map.of());

        assertThat(fx.file("tree-changed")).isEqualTo("false\n");
    }

    /// job.sh waits for the script, never for what the script left behind: the child is ended with the unit's cgroup (`KillMode=control-group`), not by job.sh.
    @Test
    void aBackgroundChildDoesNotHoldTheJob() throws Exception {
        var child = root.resolve("child.pid");

        prepared(Map.of(FILE, "sleep 600 &\necho $! > \"$CHILD\"\nexit 3\n"));
        try {
            var done = fx.phaseWithin(Duration.ofSeconds(120), "run", fx.sha, Map.of("CHILD", child.toString()), flags());

            assertThat(done.exit()).as(done.output()).isEqualTo(3);
            assertThat(child).exists();
        } finally {
            if (Files.exists(child)) {
                ProcessHandle.of(Long.parseLong(Files.readString(child).trim())).ifPresent(ProcessHandle::destroyForcibly);
            }
        }
    }

    /// job.sh's own refusal: the script never started, so there is no `script.log`, and one that an earlier run left is gone.
    @Test
    void aRefusedJobLeavesNoScriptLog() throws Exception {
        prepared(Map.of(FILE, "echo ran\n", ".mvn/maven.config", "-Dmaven.repo.local=elsewhere\n"));
        JobFixture.write(fx.out.resolve("script.log"), "stale\n");

        var done = fx.phase("run", fx.sha, Map.of(), flags());

        assertThat(done.exit()).as(done.output()).isEqualTo(3);
        assertThat(fx.file("refused")).isEqualTo("repo-local-in-config\n");
        assertThat(fx.out.resolve("script.log")).doesNotExist();
    }

    @Test
    void aWorkspaceThatCannotBeEnteredIsTheJobsFailureNotTheScripts() throws Exception {
        prepared(Map.of(FILE, "echo ran\n"));

        var done = fx.phase("run", fx.sha, Map.of(), Arrays.stream(new String[][]{{"--ws", root.resolve("absent").toString()}, flags()}).flatMap(Arrays::stream).toArray(String[]::new));

        assertThat(done.exit()).as(done.output()).isEqualTo(4);
        assertThat(fx.out.resolve("script.log")).doesNotExist();
    }

    /// Bash reads a first word that begins with `+` or `-` as its own option, so a committed file named `+x` would turn the argument `-c` into bash's and run the next word as text.
    @Test
    void aFileNamedLikeAShellOptionIsStillTheFileThatRuns() throws Exception {
        prepared(Map.of("+x", "printf 'file %s\\n' \"$*\"\nexit 5\n"));

        var done = fx.phase("run", fx.sha, Map.of(), "--runs", "1", "--script", "--", "+x", "-c", "echo${IFS}inline");

        assertThat(fx.file("script.log")).as(done.output()).isEqualTo("file -c echo${IFS}inline\n");
        assertThat(done.exit()).isEqualTo(5);
    }

    @Test
    void aFileNamedLikeAProgramIsTheCommitsFile() throws Exception {
        prepared(Map.of("ls", "echo \"mine $0\"\n"));

        var done = fx.phase("run", fx.sha, Map.of(), "--runs", "1", "--script", "--", "ls");

        assertThat(done.exit()).as(done.output()).isZero();
        assertThat(fx.file("script.log")).isEqualTo("mine ./ls\n");
    }

    /// Without the file in the workspace bash would look the bare name up on PATH.
    @Test
    void aFileGoneFromTheWorkspaceIsNotLookedUpOnThePathAndIsNotAStart() throws Exception {
        prepared(Map.of("ls", "echo mine\n"));
        Files.delete(fx.ws.resolve("ls"));

        var done = fx.phase("run", fx.sha, Map.of(), "--runs", "1", "--script", "--", "ls");

        assertThat(done.exit()).as(done.output()).isEqualTo(4);
        assertThat(fx.out.resolve("script.log")).doesNotExist();
    }

    @Test
    void aFileThatCannotBeReadIsNotAStart() throws Exception {
        prepared(Map.of(FILE, "echo ran\n"));

        var file = fx.ws.resolve(FILE);

        assertThat(file.toFile().setReadable(false, false)).isTrue();
        Assumptions.assumeFalse(Files.isReadable(file), "root reads every file");

        var done = fx.phase("run", fx.sha, Map.of(), flags());

        assertThat(done.exit()).as(done.output()).isEqualTo(4);
        assertThat(fx.out.resolve("script.log")).doesNotExist();
    }

    @Test
    void theFlagWithoutAFileIsAUsageError() throws Exception {
        prepared(Map.of());

        var done = fx.phase("run", fx.sha, Map.of(), "--script", "--");

        assertThat(done.exit()).isEqualTo(2);
        assertThat(done.output()).contains("--script names no file");
        assertThat(fx.out.resolve("script.log")).doesNotExist();
    }
}

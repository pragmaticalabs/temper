package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.GitSources;

import static org.assertj.core.api.Assertions.assertThat;

/// The fixed `/tmp` paths of a script ticket, read from a real commit by the git adapter.
class FixedTmpCheckTest {
    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"echo x > /tmp/run.log", "cp a /tmp/$1/x", "log=\"/tmp/r-$$.log\"", "curl -o/dev/null >>/tmp/x",
                            "ssh host 'ls /tmp/x'", "d=${D:-/tmp/work}", "touch /tmp/aether-ember-ports-2"})
    void aFixedPath_isRefusedNamingFileAndLine(String line) {
        var answer = check(Map.of("ops/run.sh", "#!/bin/bash\n" + line + "\n"));

        assertThat(answer.isFailure()).isTrue();
        answer.onFailure(cause -> assertThat(cause.message()).contains("ops/run.sh:2: /tmp/", "$TMPDIR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"  # writes /tmp/run.log", "echo x > \"$TMPDIR/run.log\"", "ls /tmp/aether-ember-ports",
                            "rm /tmp/aether-test-ports-shared/a", "mkdir target/tmp/x ./tmp/y \"$ROOT/tmp/z\" ${ROOT}/tmp/w /var/tmp/v",
                            "d=${TMPDIR:-/tmp}", "ls /tmp/ ",
                            "ls \"$ROOT\"/tmp/z \"$(pwd)\"/tmp/q"})
    void whatIsNoFixedPathBelowTmp_passes(String line) {
        assertThat(check(Map.of("ops/run.sh", "#!/bin/bash\n" + line + "\n")).isSuccess()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"bash ops/second.sh", "./second.sh a", "source ../ops/second.sh;echo", "bash 'second.sh'"})
    void aScriptItNames_isReadToo(String call) {
        var answer = check(Map.of("ops/run.sh", call + "\n", "ops/second.sh", "\necho > /tmp/out\n"));

        assertThat(answer.isFailure()).isTrue();
        answer.onFailure(cause -> assertThat(cause.message()).contains("ops/second.sh:2: /tmp/out"));
    }

    @Test
    void aScriptItDoesNotName_andANamedFileThatIsNoScript_areNotRead() {
        var answer = check(Map.of("ops/run.sh", "cat notes.txt\n",
                                  "ops/notes.txt", "/tmp/a\n",
                                  "ops/other.sh", "/tmp/b\n"));

        assertThat(answer.isSuccess()).isTrue();
    }

    private Result<Unit> check(Map<String, String> files) {
        var sha = commit(files);

        return FixedTmpCheck.check("ops/run.sh", paths -> GitSources.GIT.texts(directory.toString(), sha, paths));
    }

    private String commit(Map<String, String> files) {
        return Result.lift(() -> written(files)).unwrap();
    }

    private String written(Map<String, String> files) throws IOException, InterruptedException {
        for (var file : files.entrySet()) {
            Files.createDirectories(directory.resolve(file.getKey()).getParent());
            Files.writeString(directory.resolve(file.getKey()), file.getValue());
        }

        return FixtureRepo.commitAll(directory, "c");
    }
}

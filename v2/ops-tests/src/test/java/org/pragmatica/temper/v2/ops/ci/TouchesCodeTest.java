package org.pragmatica.temper.v2.ops.ci;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;


/// v2/ci/touches-code.sh: CI skips its steps when the change touches no code. Not code: docs/ and *.md. Everything else is code, one code file among docs
/// is enough, an empty diff is not code.
class TouchesCodeTest {
    private static final Path SCRIPT = Path.of("..", "ci", "touches-code.sh").toAbsolutePath().normalize();

    @TempDir
    Path repo;

    @BeforeEach
    void aRepoWithABase() throws Exception {
        git("init", "-q", "-b", "main");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        write("README.md", "base");
        git("add", "-A");
        git("commit", "-q", "-m", "base");
        git("branch", "base");
        git("checkout", "-q", "-b", "pr");
    }

    private void write(String file, String content) throws IOException {
        var p = repo.resolve(file);

        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
    }

    private String git(String... args) throws Exception {
        var command = new java.util.ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false"));

        command.addAll(List.of(args));
        return run(command);
    }

    private String run(List<String> command) throws Exception {
        var builder = HermeticProcess.builder(command);
        var out = Files.createTempFile("tc", ".txt");

        builder.directory(repo.toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());
        var p = HermeticProcess.start(builder);

        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        var text = Files.readString(out);

        Files.delete(out);
        assertThat(p.exitValue()).as("%s: %s", command, text).isEqualTo(0);
        return text.trim();
    }

    private String classify(String... files) throws Exception {
        for (var f : files) {
            write(f, "x");
        }
        git("add", "-A");
        git("commit", "-q", "--allow-empty", "-m", "pr");
        return run(List.of("bash", SCRIPT.toString(), "base"));
    }

    @ParameterizedTest
    @CsvSource({
        "docs/a.txt, false",
        "docs/deep/x.png, false",
        "README.md, false",
        "v2/notes/design.md, false",
        "v2/pom.xml, true",
        "v2/x/src/main/java/A.java, true",
        "ops/v2/setup/pack, true",
        "README.md.bak, true",
        ".github/workflows/ci.yml, true",
        "docsx/a.txt, true"
    })
    void oneFileIsClassified(String file, boolean code) throws Exception {
        assertThat(classify(file)).isEqualTo("code=" + code);
    }

    @Test
    void oneCodeFileAmongDocsIsCode() throws Exception {
        assertThat(classify("docs/a.md", "v2/B.java", "docs/z.md")).isEqualTo("code=true");
    }

    @Test
    void anEmptyDiffIsNotCode() throws Exception {
        assertThat(classify()).isEqualTo("code=false");
    }

    @Test
    void severalDocsAreNotCode() throws Exception {
        assertThat(classify("docs/a.md", "README.md", "v2/notes/design.md")).isEqualTo("code=false");
    }
}

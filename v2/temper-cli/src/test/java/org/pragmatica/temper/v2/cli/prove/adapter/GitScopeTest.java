package org.pragmatica.temper.v2.cli.prove.adapter;

import org.pragmatica.temper.v2.cli.prove.Scope;
import org.pragmatica.temper.v2.cli.prove.ScopeInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The git side of the scope (temper#553) on a real repository: objects only, never the working tree.
class GitScopeTest {
    private static final String ROOT = "<project><groupId>g</groupId><artifactId>root</artifactId><modules><module>a</module><module>b</module></modules></project>";

    @TempDir
    Path repo;

    private String git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", repo.toString(), "-c", "gc.auto=0", "-c", "maintenance.auto=false",
                                                    "-c", "gc.autoDetach=false", "-c", "user.name=t", "-c", "user.email=t@example.invalid",
                                                    "-c", "commit.gpgsign=false"));
        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor()).as(String.join(" ", command) + ": " + output).isZero();
        return output;
    }

    private void write(String path, String text) throws IOException {
        var file = repo.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private String commit() throws IOException, InterruptedException {
        git("add", "-A");
        git("commit", "-q", "--allow-empty", "-m", "c");
        return git("rev-parse", "HEAD").strip();
    }

    private String start() throws IOException, InterruptedException {
        git("init", "-q", "-b", "main");
        write("pom.xml", ROOT);
        write("a/pom.xml", "<project><groupId>g</groupId><artifactId>a</artifactId></project>");
        write("b/pom.xml", "<project><groupId>g</groupId><artifactId>b</artifactId></project>");
        write("a/src/Moved.java", "class Moved {}\n");
        return commit();
    }

    private String refusal(String base, String head) {
        return GitScope.read(repo.toString(), base, head).fold(cause -> cause.message(), input -> "not refused: " + input.changed());
    }

    @Test
    void movedFileAndOddName_areBothOwned_andTheWorkingTreeIsNotRead() throws IOException, InterruptedException {
        var base = start();
        git("switch", "-q", "-c", "work");
        Files.createDirectories(repo.resolve("b/src"));
        git("mv", "a/src/Moved.java", "b/src/Moved.java");
        write("b/src/my \u00fcber file.txt", "x");
        var head = commit();
        git("switch", "-q", "main");
        write("base-only.txt", "x");
        var newer = commit();
        write("a/pom.xml", "<broken");

        var input = GitScope.read(repo.toString(), newer, head).unwrap();

        assertThat(input.changed()).containsExactlyInAnyOrder("a/src/Moved.java", "b/src/Moved.java", "b/src/my \u00fcber file.txt");
        assertThat(input.head()).containsOnlyKeys("pom.xml", "a/pom.xml", "b/pom.xml");
        assertThat(input.branchPoint().get("pom.xml")).isEqualTo(ROOT);
        assertThat(Scope.scope(input, PomXml.pomXml()).unwrap().changed()).containsExactly("a", "b");
        assertThat(base).isNotEqualTo(newer);
    }

    @Test
    void mavenConfig_isReadWithThePoms() throws IOException, InterruptedException {
        var base = start();
        write(".mvn/maven.config", "-T\n1C\n");
        var head = commit();

        var input = GitScope.read(repo.toString(), base, head).unwrap();

        assertThat(input.head().get(".mvn/maven.config")).isEqualTo("-T\n1C\n");
    }

    @Test
    void aMissingRef_isRefusedNamingIt() throws IOException, InterruptedException {
        var base = start();

        assertThat(refusal("no-such-base", base)).contains("no-such-base");
        assertThat(refusal(base, "no-such-head")).contains("no-such-head");
    }

    @Test
    void noBranchPoint_isRefusedNamingTheRefs() throws IOException, InterruptedException {
        start();
        git("switch", "-q", "--orphan", "island");
        commit();

        assertThat(refusal("main", "island")).contains("main").contains("island").contains("branch point");
    }

    @Test
    void twoBranchPoints_areRefused() throws IOException, InterruptedException {
        start();
        git("switch", "-q", "-c", "x");
        write("x.txt", "x");
        var x = commit();
        git("switch", "-q", "-c", "y", "main");
        write("y.txt", "y");
        var y = commit();
        git("merge", "-q", "--no-ff", "-m", "m", x);
        git("switch", "-q", "x");
        git("merge", "-q", "--no-ff", "-m", "m", y);

        assertThat(refusal("x", "y")).contains("x").contains("y").contains("branch point");
    }
}

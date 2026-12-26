package org.pragmatica.temper.v2.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.adapter.GitSources;

import static org.assertj.core.api.Assertions.assertThat;

/// The path entries of `-pl` and `-rf` against the reactor of a real commit, read by the git adapter.
class ReactorPathCheckTest {
    @TempDir
    Path directory;

    private String sha;

    @BeforeEach
    void commit() throws IOException, InterruptedException {
        write(Map.of("pom.xml", pom("<modules><module>lib</module><module>examples</module></modules>"
                                    + "<profiles><profile><modules><module>extra</module></modules></profile></profiles>"),
                     "lib/pom.xml", pom(""),
                     "extra/pom.xml", pom(""),
                     "examples/pom.xml", pom("<modules><module>shop</module></modules>"),
                     "examples/shop/pom.xml", pom(""),
                     "examples/url-shortener/pom.xml", pom("<modules><module>api</module></modules>"),
                     "examples/url-shortener/api/pom.xml", pom("")));
        sha = FixtureRepo.commitAll(directory, "c");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-pl examples/url-shortener", "--projects=lib,examples/url-shortener", "-pl=examples/url-shortener",
                            "-pl !examples/url-shortener", "-rf examples/url-shortener", "--resume-from=examples/url-shortener"})
    void aPathOutsideTheReactor_isRefusedNamingItAndTheWayOut(String selection) {
        var answer = check(selection);

        assertThat(answer.isFailure()).isTrue();
        answer.onFailure(cause -> assertThat(cause.message()).contains("examples/url-shortener: this pom is outside the reactor at " + sha,
                                                                       "build it with -f examples/url-shortener/pom.xml"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-pl lib,extra,examples/shop,.", "-pl ./lib/,!lib", "-pl :nowhere,g:nowhere", "-pl ?nowhere", "-rf :nowhere",
                            "-f examples/url-shortener/pom.xml -pl api", "-f examples/url-shortener -pl api",
                            "--file=examples/pom.xml -rf shop", "-f absent/pom.xml -pl nowhere", "verify"})
    void aPathInsideTheReactor_orOneLeftToMaven_passes(String selection) {
        assertThat(check(selection).isSuccess()).isTrue();
    }

    @Test
    void underAnotherRootPom_thePathsAreTakenFromItsDirectory() {
        check("-f examples/url-shortener/pom.xml -pl lib").onFailure(cause -> assertThat(cause.message()).contains("-f examples/url-shortener/lib/pom.xml"))
                                                        .onSuccess(_ -> assertThat(false).as("lib is not under url-shortener").isTrue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<project>", ""})
    void aPomTheWalkCannotRead_letsTheSubmitPass(String broken) throws IOException, InterruptedException {
        write(Map.of("lib/pom.xml", broken));
        sha = FixtureRepo.commitAll(directory, "broken");

        assertThat(check("-pl nowhere").isSuccess()).isTrue();
    }

    @Test
    void theWorkingTreeIsNotRead() throws IOException {
        write(Map.of("pom.xml", pom("<modules><module>examples/url-shortener</module></modules>")));

        assertThat(check("-pl examples/url-shortener").isFailure()).isTrue();
    }

    private Result<List<String>> check(String selection) {
        var command = new ArrayList<>(List.of(selection.split(" ")));

        return ReactorPathCheck.check("build",
                                      sha,
                                      command,
                                      (root, paths) -> GitSources.GIT.outsideReactor(directory.toString(), sha, root, paths));
    }

    private void write(Map<String, String> files) throws IOException {
        for (var file : files.entrySet()) {
            Files.createDirectories(directory.resolve(file.getKey()).getParent());
            Files.writeString(directory.resolve(file.getKey()), file.getValue());
        }
    }

    private static String pom(String body) {
        return "<project><groupId>g</groupId><artifactId>a</artifactId><version>1</version>" + body + "</project>";
    }
}

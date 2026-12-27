package org.pragmatica.temper.v2.ops;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #288: a fixture's git commit can leave a detached `git maintenance` / `gc --auto` running in the fixture repo; it creates and deletes
/// files under `.git` (objects/maintenance.lock) while a test walks the tree (NoSuchFileException). The invariant is that no background
/// git process runs in any fixture repo, so every fixture repo is configured quiet when it is created.
class FixtureGitQuietTest {
    /// A fixture repo anywhere in the reactor: any test source that runs `git init` (a `"init"` argument) must name the quiet settings.
    /// A new fixture helper without them goes red here.
    @Test
    void everyFixtureGitHelperInTheReactorNamesTheQuietSettings() throws IOException {
        var reactor = Path.of("..").toAbsolutePath().normalize();
        var offenders = new ArrayList<String>();

        try (var modules = Files.list(reactor)) {
            for (var module : (Iterable<Path>) modules.filter(m -> Files.isDirectory(m.resolve("src/test/java")))::iterator) {
                try (var files = Files.walk(module.resolve("src/test/java"))) {
                    for (var file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java") && !p.getFileName().toString().equals("FixtureGitQuietTest.java"))::iterator) {
                        var text = Files.readString(file);

                        if (text.contains("\"init\"") && !(text.contains("maintenance.auto") && text.contains("gc.auto") && text.contains("gc.autoDetach"))) {
                            offenders.add(reactor.relativize(file).toString());
                        }
                    }
                }
            }
        }
        assertThat(offenders).as("<<fixture git helpers without gc.auto/maintenance.auto/gc.autoDetach>>").isEmpty();
    }
}

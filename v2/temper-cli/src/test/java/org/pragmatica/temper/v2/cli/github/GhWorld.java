package org.pragmatica.temper.v2.cli.github;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.adapter.GhGitHub;
import org.pragmatica.temper.v2.cli.adapter.GhProcess;

/// One fake GitHub (a state directory) plus the real `gh` executable in front of it: a shim script on a PATH of its own that `exec`s `FakeGh`.
/// The adapter finds `gh` through that PATH exactly as production finds the real one.
final class GhWorld {
    static final String REPO = "pragmaticalabs/pragmatica";
    static final String BASE = "release-1.0.0-rc6";
    static final String NODE = "PR_kwDOnode7";
    static final String H1 = "1111111111111111111111111111111111111111";
    static final String H2 = "2222222222222222222222222222222222222222";
    static final String T0 = "2026-12-04T10:00:00Z";
    static final String T1 = "2026-12-04T10:05:00Z";

    private final Path dir;
    private final Path bin;

    private GhWorld(Path dir) {
        this.dir = dir;
        this.bin = dir.resolve("bin");
    }

    static GhWorld create(Path tmp) {
        try {
            var world = new GhWorld(tmp);
            Files.createDirectories(world.bin);
            Files.createDirectories(tmp.resolve("runs"));
            var shim = world.bin.resolve("gh");
            Files.writeString(shim,
                              "#!/bin/sh\nexec '" + Path.of(System.getProperty("java.home"), "bin", "java")
                              + "' -cp \"$FAKE_GH_CP\" org.pragmatica.temper.v2.cli.github.FakeGh \"$@\"\n");
            Files.setPosixFilePermissions(shim, PosixFilePermissions.fromString("rwxr-xr-x"));
            world.write(world.seed());
            return world;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Properties seed() {
        var p = new Properties();
        p.setProperty("repo", REPO);
        p.setProperty("pr", "7");
        p.setProperty("node_id", NODE);
        p.setProperty("state", "OPEN");
        p.setProperty("base", BASE);
        p.setProperty("head", H1);
        p.setProperty("draft", "true");
        p.setProperty("rules." + BASE, "build,test");
        return p;
    }

    Properties state() {
        try (var in = Files.newBufferedReader(dir.resolve("state.properties"))) {
            var p = new Properties();
            p.load(in);
            return p;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    GhWorld set(String key, String value) {
        var p = state();
        p.setProperty(key, value);
        write(p);
        return this;
    }

    /// Rows are `name status conclusion started completed`, `-` for none.
    GhWorld runs(String sha, String... rows) {
        try {
            Files.writeString(dir.resolve("runs").resolve(sha + ".tsv"), String.join("\n", rows).replace(' ', '\t') + "\n");
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String calls() {
        try {
            return Files.exists(dir.resolve("calls.log")) ? Files.readString(dir.resolve("calls.log")) : "";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    GhGitHub github() {
        return github(REPO, Duration.ofSeconds(60), bin.toString());
    }

    GhGitHub github(String repo, Duration timeout, String path) {
        return GhGitHub.ghGitHub(repo,
                                 GhProcess.ghProcess(timeout,
                                                     Map.of("PATH", path, "FAKE_GH_STATE", dir.toString(), "FAKE_GH_CP",
                                                            System.getProperty("java.class.path"))));
    }

    Path emptyBin() {
        try {
            return Files.createDirectories(dir.resolve("emptybin"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Cause cause(Result<?> result) {
        return ((Result.Failure<?>) result).cause();
    }

    static <T> T value(Result<T> result) {
        return result.unwrap();
    }

    private void write(Properties p) {
        try (var w = Files.newBufferedWriter(dir.resolve("state.properties"))) {
            p.store(w, null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<String> names(List<CheckRun> runs) {
        return runs.stream().map(CheckRun::name).toList();
    }
}

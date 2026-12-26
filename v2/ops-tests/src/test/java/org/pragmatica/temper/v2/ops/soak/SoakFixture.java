package org.pragmatica.temper.v2.ops.soak;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.pragmatica.temper.v2.ops.HermeticProcess;

/// What every soak-tooling test shares: where the scripts are, and one way to run them (python3 -I over a cleared environment, a PATH of
/// /usr/bin:/bin plus the caller's extra directory). The scripts live in `ops/v2/soak` (the working directory is this module).
final class SoakFixture {
    static final Path SOAK = Path.of("..", "..", "ops", "v2", "soak").toAbsolutePath().normalize();
    static final Path RAW_BUILDER = Path.of("src", "test", "resources", "soak", "soak_raw.py").toAbsolutePath();

    record Result(int rc, String out, String err) {}

    private SoakFixture() {}

    static Path script(String name) {
        return SOAK.resolve(name);
    }

    static Result py(Path script, String... args) throws IOException, InterruptedException {
        return py(script, Map.of(), null, args);
    }

    static Result py(Path script, Map<String, String> env, String stdin, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("python3", "-I", script.toString()));

        command.addAll(List.of(args));
        return launch(command, env, stdin);
    }

    static Result launch(List<String> command, Map<String, String> env, String stdin) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("soak-out", ".txt");
        var err = Files.createTempFile("soak-err", ".txt");

        builder.environment().put("PATH", "/usr/bin:/bin");
        builder.environment().put("HOME", out.getParent().toString());
        builder.environment().putAll(env);
        builder.redirectOutput(out.toFile());
        builder.redirectError(err.toFile());
        var process = HermeticProcess.start(builder);

        try (var in = process.getOutputStream()) {
            if (stdin != null) {
                in.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        }
        var rc = process.waitFor();
        var result = new Result(rc, Files.readString(out), Files.readString(err));

        Files.delete(out);
        Files.delete(err);
        return result;
    }

    /// The baseline raw/ set (every row passes), with `row` broken when it is not empty.
    static Path rawSet(Path dir, String row) throws IOException, InterruptedException {
        var result = launch(List.of("python3", "-I", RAW_BUILDER.toString(), dir.toString(), row), Map.of(), null);

        if (result.rc() != 0) {
            throw new IllegalStateException("soak_raw.py failed: " + result.err());
        }
        return dir;
    }
}

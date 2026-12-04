package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.pragmatica.temper.testsupport.HermeticProcess;


/// The gate's root read scripts under `ops/v2/gate/lib` and a runner for them: an empty environment plus what the caller names,
/// stdout and stderr kept apart.
final class GateScripts {
    static final Path LIB = Path.of("..", "ops", "v2", "gate", "lib").toAbsolutePath().normalize();
    static final Path DRIFT_READ = LIB.resolve("drift-read");
    static final Path CONTROLLER_HOSTS = LIB.resolve("controller-hosts");

    record Out(int rc, String out, String err) {}

    private GateScripts() {}

    static Out run(List<String> command, Map<String, String> env) throws IOException, InterruptedException {
        return run(command, env, 120);
    }

    /// As above, with the bound after which the script is killed and the test fails: a hang is a red test in seconds.
    static Out run(List<String> command, Map<String, String> env, int timeoutSeconds) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(new ArrayList<>(command)));
        var stdout = Files.createTempFile("gate-out", ".txt");
        var stderr = Files.createTempFile("gate-err", ".txt");

        builder.environment().putAll(env);
        builder.redirectOutput(stdout.toFile());
        builder.redirectError(stderr.toFile());
        var process = builder.start();

        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();

            throw new AssertionError("timed out: " + command);
        }

        var out = new Out(process.exitValue(), Files.readString(stdout), Files.readString(stderr));

        Files.delete(stdout);
        Files.delete(stderr);

        return out;
    }
}

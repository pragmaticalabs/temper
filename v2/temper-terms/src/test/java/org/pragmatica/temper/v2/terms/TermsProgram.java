package org.pragmatica.temper.v2.terms;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/// Runs the real temper-terms program (python3 -I <script> args...), the way its shebang does. The child is always
/// reaped before run() returns, so no test leaves a process behind.
final class TermsProgram {
    private static final long DEADLINE_SECONDS = 30;

    private TermsProgram() {}

    record Outcome(int exit, String stdout, String stderr) {}

    static Path script() {
        return Path.of(System.getProperty("temper.terms.script"));
    }

    static Outcome run(String... args) {
        return runWith(List.of("python3", "-I", script().toString()), List.of(args));
    }

    static Outcome runWith(List<String> prefix, List<String> args) {
        var command = new ArrayList<>(prefix);
        command.addAll(args);
        try {
            return exec(command);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("cannot run " + command, e);
        }
    }

    private static Outcome exec(List<String> command) throws IOException, InterruptedException {
        var out = Files.createTempFile("terms-out", ".txt");
        var err = Files.createTempFile("terms-err", ".txt");
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectInput(new File("/dev/null"))
                                                 .redirectOutput(out.toFile())
                                                 .redirectError(err.toFile())
                                                 .start();
            if (!process.waitFor(DEADLINE_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("no exit in " + DEADLINE_SECONDS + "s: " + command);
            }
            return new Outcome(process.exitValue(), text(out), text(err));
        } finally {
            if (process != null) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
            Files.deleteIfExists(out);
            Files.deleteIfExists(err);
        }
    }

    private static String text(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }
}

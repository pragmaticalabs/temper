package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/// A fake `temper-terms` executable that follows the CLI contract's observable shape: it records its arguments, prints what
/// the test says and exits as the test says (or kills itself with SIGKILL). The script is written ONCE per JVM and only
/// its data files change between tests, so no test writes an executable and runs it in the same breath (a fresh executable
/// held open for writing fails exec with ETXTBSY if another thread forks meanwhile).
final class FakeTerms {
    private static final String SCRIPT = """
                                         #!/bin/sh
                                         d=${0%/*}
                                         printf '%s\\n' "$*" > "$d/args"
                                         cat "$d/out"
                                         if [ -f "$d/kill" ]; then kill -9 $$; fi
                                         exit "$(cat "$d/exit")"
                                         """;
    private static final FakeTerms SHARED = create();

    private final Path directory;

    private FakeTerms(Path directory) {
        this.directory = directory;
    }

    static FakeTerms shared() {
        return SHARED;
    }

    private static FakeTerms create() {
        try {
            var directory = Files.createTempDirectory("fake-terms");
            var script = directory.resolve("temper-terms");

            directory.toFile().deleteOnExit();
            Files.writeString(script, SCRIPT);
            script.toFile().setExecutable(true);
            script.toFile().deleteOnExit();
            return new FakeTerms(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Path program() {
        return directory.resolve("temper-terms");
    }

    TermsClient client() {
        return TermsClient.termsClient(program(), Runner::process);
    }

    /// The next run prints `output` and exits with `exitCode`.
    void behaves(int exitCode, String output) {
        write("out", output);
        write("exit", Integer.toString(exitCode));
        remove("kill");
    }

    /// The next run prints nothing and is killed by SIGKILL (a signal, not an exit code).
    void killedBySignal() {
        behaves(0, "");
        write("kill", "");
    }

    /// The arguments of the last run, space-joined.
    String lastArguments() {
        return read("args").strip();
    }

    private void write(String name, String content) {
        try {
            var file = directory.resolve(name);

            Files.writeString(file, content);
            file.toFile().deleteOnExit();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String read(String name) {
        try {
            return Files.readString(directory.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void remove(String name) {
        try {
            Files.deleteIfExists(directory.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

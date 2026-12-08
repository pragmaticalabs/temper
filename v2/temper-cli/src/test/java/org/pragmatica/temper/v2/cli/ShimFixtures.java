package org.pragmatica.temper.v2.cli;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import javax.tools.ToolProvider;

/// Test helpers for the shim and installer tests: run a script in a fixture HOME, and build a one-class jar whose main prints
/// its parent pid and its arguments (a real JVM behind the shim, so "the JVM's parent" is measured, not assumed).
final class ShimFixtures {
    static final Path SHIM_DIR = Path.of("src", "main", "shim");

    record Ran(int code, String out, String err) {}

    private ShimFixtures() {}

    static Ran run(Path script, Map<String, String> env, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>();
        command.add(script.toAbsolutePath().toString());
        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command);
        builder.environment().putAll(env);
        var process = builder.start();
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var pumpOut = Thread.startVirtualThread(() -> pump(process.getInputStream(), out));
        var pumpErr = Thread.startVirtualThread(() -> pump(process.getErrorStream(), err));

        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("script did not finish in 60 s: " + script);
        }
        pumpOut.join();
        pumpErr.join();
        return new Ran(process.exitValue(), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static void pump(java.io.InputStream in, ByteArrayOutputStream sink) {
        try (in) {
            in.transferTo(sink);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /// A jar whose `Main-Class` prints the parent pid on line 1 and each argument on its own line after it.
    static Path parentPidJar(Path dir) throws IOException {
        var source = dir.resolve("P.java");

        Files.writeString(source,
                          "public class P { public static void main(String[] a) {"
                          + " System.out.println(ProcessHandle.current().parent().get().pid());"
                          + " for (var x : a) System.out.println(x); } }");
        var classes = Files.createDirectories(dir.resolve("classes"));
        var status = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(), source.toString());

        if (status != 0) {
            throw new IllegalStateException("compiling P.java failed: " + status);
        }
        var manifest = new Manifest();

        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, "P");
        var jar = dir.resolve("p.jar");

        try (var out = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            out.putNextEntry(new JarEntry("P.class"));
            out.write(Files.readAllBytes(classes.resolve("P.class")));
            out.closeEntry();
        }
        return jar;
    }

    /// The real layout: `<dir>/bin/temper` (the shim) with `<dir>/lib/temper-cli.jar` beside it. Returns the shim.
    static Path installShim(Path dir, Path jar) throws IOException {
        var bin = Files.createDirectories(dir.resolve("bin"));
        var lib = Files.createDirectories(dir.resolve("lib"));
        var shim = Files.copy(SHIM_DIR.resolve("temper"), bin.resolve("temper"));

        Files.setPosixFilePermissions(shim, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.copy(jar, lib.resolve("temper-cli.jar"));
        return shim;
    }

    static Path javaBinary() {
        return Path.of(System.getProperty("java.home"), "bin", "java");
    }
}

package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.pragmatica.temper.v2.ops.HermeticProcess;

/// A fake host for `ops/v2/lib/root-io`: a temp tree whose directories are owned by the test user and mode 0755, laid out as the ops
/// tree is (`ops/lib/root-io`, `ops/cutover/caller`), plus a fake root (`root/`), fake tools (`tools/`) and a decoy directory.
///
/// THE SEAM. The build runs unprivileged, so nothing here is owned by uid 0. [Call] passes `--seam-anchor <base> --seam-uid <test uid>`:
/// root-io then (a) starts every trust walk at the anchor instead of `/`, so the temp dirs above it are not judged, and (b) accepts the
/// test uid as "root-owned". It bypasses exactly: the chain `/` -> anchor, and the uid-0 requirement. It keeps: O_NOFOLLOW on every
/// step, fstat on every fd, the group/other-writable check, the caller/location rules, the exit-code mapping. It is refused with root
/// `/` and when run as uid 0 (see [RootIoTest]). Rehearsal-host checks: real uid-0 ownership, `/` -> anchor chain, `/usr/bin/git`.
final class RootIoFixture {
    static final Path ROOT_IO = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();

    record Out(int rc, String out, String err) {}

    final Path base;
    final Path root;
    final Path lib;
    final Path rootIo;
    final Path caller;
    final Path tools;
    final Path decoy;
    final int uid;

    RootIoFixture(Path base) throws IOException {
        this.base = base.toRealPath();
        this.uid = (Integer) Files.getAttribute(this.base, "unix:uid");
        dir(this.base, "rwxr-xr-x");
        root = dir(this.base.resolve("root"), "rwxr-xr-x");
        var ops = dir(this.base.resolve("ops"), "rwxr-xr-x");
        lib = dir(ops.resolve("lib"), "rwxr-xr-x");
        var cutover = dir(ops.resolve("cutover"), "rwxr-xr-x");
        tools = dir(this.base.resolve("tools"), "rwxr-xr-x");
        decoy = dir(this.base.resolve("decoy"), "rwxr-xr-x");
        rootIo = lib.resolve("root-io");
        Files.copy(ROOT_IO, rootIo);
        mode(rootIo, "rwxr-xr-x");
        caller = cutover.resolve("caller");
        Files.writeString(caller, "#!/bin/sh\n\"$@\"\nexit $?\n");
        mode(caller, "rwxr-xr-x");
        dir(root.resolve("etc"), "rwxr-xr-x");
    }

    static Path dir(Path path, String mode) throws IOException {
        Files.createDirectories(path);
        mode(path, mode);
        return path;
    }

    static void mode(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    /// A file of the fake root (parents created 0755), mode 0644.
    Path file(String path, String content) throws IOException {
        var target = root.resolve(path.substring(1));

        // top-down: each missing parent is made 0755 itself (a bottom-up createDirectories left the upper ones at the host's umask, which root-io's walk refuses)
        var rel = root.relativize(target.getParent());
        var d = root;

        for (var part : rel) {
            d = d.resolve(part);
            if (!Files.exists(d)) {
                dir(d, "rwxr-xr-x");
            }
        }
        Files.writeString(target, content);
        mode(target, "rw-r--r--");
        return target;
    }

    Path tool(String name, String script) throws IOException {
        var path = tools.resolve(name);

        Files.writeString(path, "#!/bin/sh\n" + script + "\n");
        mode(path, "rwxr-xr-x");
        return path;
    }

    String text(Path path) throws IOException {
        return Files.readString(path);
    }

    Call call() {
        return new Call();
    }

    /// One root-io invocation; every default is the well-formed call and a test changes exactly one thing.
    final class Call {
        Path exe = rootIo;
        Path directory = null;
        String rootArg = root.toString();
        Path callerArg = caller;
        final List<String> trust = new ArrayList<>();
        final List<String> seam = new ArrayList<>(List.of("--seam-anchor", base.toString(), "--seam-uid", Integer.toString(uid)));
        final Map<String, String> env = new HashMap<>();
        String stdin = "";
        byte[] stdinBytes = null;
        int softLimitSeconds = 0;
        final List<String> prefix = new ArrayList<>();

        Call prefix(String... command) {
            prefix.addAll(List.of(command));
            return this;
        }

        Call exe(Path value) {
            exe = value;
            return this;
        }

        Call directory(Path value) {
            directory = value;
            return this;
        }

        Call root(String value) {
            rootArg = value;
            return this;
        }

        /// The script that runs root-io as its child: root-io derives its caller from the process tree, so every call has one.
        Call caller(Path value) {
            callerArg = value;
            return this;
        }

        Call trust(Path value) {
            trust.add(value.toString());
            return this;
        }

        Call seamUid(int value) {
            seam.set(3, Integer.toString(value));
            return this;
        }

        Call noSeam() {
            seam.clear();
            return this;
        }

        Call swap(String name, Path target) {
            seam.addAll(List.of("--seam-swap", name + "=" + target));
            return this;
        }

        /// The test seam makes the directory `name` (0755, a file inside) just before the mkdir of `name` runs: the window a check-then-make would have.
        Call mkdirRace(String name) {
            seam.addAll(List.of("--seam-mkdir-race", name));
            return this;
        }

        /// The test seam delivers SIGTERM to root-io itself right after the `n`th host change is noted and before it is made: a
        /// signal at a place the test chooses, no sleeping, no racing.
        Call termAfter(int n) {
            seam.addAll(List.of("--seam-term-after", Integer.toString(n)));
            return this;
        }

        Call env(String name, String value) {
            env.put(name, value);
            return this;
        }

        /// A call that may legitimately not answer: after `seconds` it and its children are killed and the answer is rc -1 with
        /// "NO ANSWER" on stderr, so the test asserts on it instead of the harness throwing.
        Call softLimit(int seconds) {
            softLimitSeconds = seconds;
            return this;
        }

        Call stdin(String value) {
            stdin = value;
            return this;
        }

        /// Binary stdin (an archive): written as given, no charset.
        Call stdinBytes(byte[] value) {
            stdinBytes = value;
            return this;
        }

        /// The gid the test seam lets the group `temper` stand for (`--seam-gid`): a test cannot create the host's group.
        Call seamGid(int gid) {
            seam.addAll(List.of("--seam-gid", Integer.toString(gid)));
            return this;
        }

        /// The uid the test seam lets the user `temper` stand for (`--seam-owner`): a test cannot create the host's user.
        Call seamOwner(int uid) {
            seam.addAll(List.of("--seam-owner", Integer.toString(uid)));
            return this;
        }

        Out run(String... sub) throws IOException, InterruptedException {
            var command = new ArrayList<String>();

            command.add(callerArg.toString());
            command.addAll(prefix);
            command.add(exe.toString());
            if (rootArg != null) {
                command.addAll(List.of("--root", rootArg));
            }
            trust.forEach(t -> command.addAll(List.of("--trust", t)));
            command.addAll(seam);
            command.addAll(List.of(sub));
            return exec(command);
        }

        /// The command exactly as given, no defaults added (usage errors).
        Out raw(String... command) throws IOException, InterruptedException {
            return exec(List.of(command));
        }

        private Out exec(List<String> command) throws IOException, InterruptedException {
            var builder = HermeticProcess.cleared(HermeticProcess.builder(new ArrayList<>(command)));
            var stdoutFile = Files.createTempFile("rootio-out", ".bin");
            var stderrFile = Files.createTempFile("rootio-err", ".txt");
            var stdinFile = Files.createTempFile("rootio-in", ".bin");

            Files.write(stdinFile, stdinBytes != null ? stdinBytes : stdin.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            builder.environment().putAll(env);
            builder.redirectInput(stdinFile.toFile());
            builder.redirectOutput(stdoutFile.toFile());
            builder.redirectError(stderrFile.toFile());
            if (directory != null) {
                builder.directory(directory.toFile());
            }
            var process = HermeticProcess.start(builder);

            var noAnswer = false;

            if (!process.waitFor(softLimitSeconds > 0 ? softLimitSeconds : 60, TimeUnit.SECONDS)) {
                if (softLimitSeconds == 0) {
                    process.destroyForcibly();
                    throw new AssertionError("timed out: " + command);
                }
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor();
                noAnswer = true;
            }
            var out = new Out(noAnswer ? -1 : process.exitValue(), Files.readString(stdoutFile),
                              noAnswer ? "NO ANSWER after " + softLimitSeconds + " s" : Files.readString(stderrFile));

            Files.delete(stdoutFile);
            Files.delete(stderrFile);
            Files.delete(stdinFile);
            return out;
        }
    }
}

package org.pragmatica.temper.v2.ops.install;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.pragmatica.temper.v2.ops.HermeticProcess;


/// A fake root for the `temper-install` controller and terms subcommands (INSTALL C2, C3). `root/` is the host's `/`; the layout `work/ops/v2/{lib,install}`
/// mirrors the host's, so the fragment finds root-io where it expects it, and `work` is the seam anchor. `src/` is a one-commit git checkout holding temper-terms.
/// The fragment runs through `entry.py` (python3 -IS), which is a test entry and not a dispatcher.
final class InstallFixture {
    static final Path ROOT_IO = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();
    static final Path FRAGMENT = Path.of("..", "..", "ops", "v2", "install", "temper-install-controller.py-fragment").toAbsolutePath().normalize();
    static final Path ENTRY = Path.of("src", "test", "resources", "install", "entry.py").toAbsolutePath().normalize();
    static final String TIP = "0123456789abcdef0123456789abcdef01234567";
    static final String OLD_TIP = "fedcba9876543210fedcba9876543210fedcba98";
    static final String ZIP_NAME = "temperd-terra.zip";
    static final String LIB = "usr/local/lib/temper-v2";
    static final String TERMS_SUBDIR = "v2/temper-terms/src/main/python";
    static final String TERMS_BODY = "#!/usr/bin/python3 -IS\n# temper-terms, fixture\n";

    record Out(int rc, String out) {}

    /// A release as the build makes it: the zip, its sha256, and the parts a test may want to change.
    record Release(byte[] zip, String sha) {}

    final Path work;
    final Path root;
    final Path src;
    final String uid;

    InstallFixture(Path work) throws Exception {
        this.work = work;
        this.root = work.resolve("root");
        this.src = work.resolve("src");
        this.uid = Files.getAttribute(work, "unix:uid").toString();
        dir(work);
        dir(work.resolve("ops"));
        dir(work.resolve("ops/v2"));
        dir(work.resolve("ops/v2/lib"));
        dir(work.resolve("ops/v2/install"));
        Files.copy(ROOT_IO, work.resolve("ops/v2/lib/root-io"));
        Files.copy(ENTRY, work.resolve("ops/v2/install/entry.py"));
        Files.copy(FRAGMENT, work.resolve("ops/v2/install/temper-install-controller.py-fragment"));
        Files.setPosixFilePermissions(work.resolve("ops/v2/lib/root-io"), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(work.resolve("ops/v2/install/entry.py"), PosixFilePermissions.fromString("rw-r--r--"));
        Files.setPosixFilePermissions(work.resolve("ops/v2/install/temper-install-controller.py-fragment"), PosixFilePermissions.fromString("rw-r--r--"));
        dir(root);

        for (var p : List.of("srv", "srv/temper", "usr", "usr/local", "usr/local/lib", LIB)) {
            dir(root.resolve(p));
        }
        writeSource();
    }

    static Path dir(Path path) throws IOException {
        Files.createDirectories(path);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }

    // ---- the release -----------------------------------------------------------------------------------------------------------------------

    static String sha(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /// The zip the terra assemble makes: `bin/terra`, `application/`, `lib/*.jar` and `SHA256SUMS` (`<hex>  lib/<name>` per jar), at the root.
    static Map<String, String> files() throws Exception {
        var files = new LinkedHashMap<String, String>();

        files.put(".terra-distribution", "Terra distribution format 1\n");
        files.put("bin/terra", "#!/bin/sh\nexit 0\n");
        files.put("application/blueprint.toml", "x = 1\n");
        files.put("lib/a.jar", "JAR-A");
        files.put("lib/b.jar", "JAR-B");
        files.put("SHA256SUMS", sums(files));
        return files;
    }

    static String sums(Map<String, String> files) throws Exception {
        var out = new StringBuilder();

        for (var e : files.entrySet()) {
            if (e.getKey().startsWith("lib/")) {
                out.append(sha(e.getValue().getBytes(StandardCharsets.UTF_8))).append("  ").append(e.getKey()).append('\n');
            }
        }
        return out.toString();
    }

    static byte[] zip(Map<String, String> files) throws IOException {
        var buffer = new ByteArrayOutputStream();

        try (var z = new ZipOutputStream(buffer)) {
            z.setLevel(0);
            for (var dir : List.of("bin/", "application/", "lib/")) {
                z.putNextEntry(new ZipEntry(dir));
                z.closeEntry();
            }
            for (var e : files.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return buffer.toByteArray();
    }

    static Release release(Map<String, String> files) throws Exception {
        var bytes = zip(files);

        return new Release(bytes, sha(bytes));
    }

    /// The incoming dir the owner copies the release into (root-owned): the zip and `RELEASE-<TIP>.sha256`, whose line states `releaseSha` for the zip.
    String publish(byte[] zip, String releaseSha) throws IOException {
        var incoming = dir(root.resolve("srv/temper/incoming"));
        var tipDir = dir(incoming.resolve(TIP));

        Files.write(tipDir.resolve(ZIP_NAME), zip);
        Files.writeString(tipDir.resolve("RELEASE-" + TIP + ".sha256"), releaseSha + "  " + ZIP_NAME + "\n");
        Files.setPosixFilePermissions(tipDir.resolve(ZIP_NAME), PosixFilePermissions.fromString("rw-r--r--"));
        Files.setPosixFilePermissions(tipDir.resolve("RELEASE-" + TIP + ".sha256"), PosixFilePermissions.fromString("rw-r--r--"));
        return "/srv/temper/incoming/" + TIP + "/" + ZIP_NAME;
    }

    /// root-io is replaced by a bash wrapper around the real one (moved to root-io.real): `body` runs first and may `exec` the real one as "$(dirname "$0")/root-io.real".
    void wrapRootIo(String body) throws IOException {
        var rio = work.resolve("ops/v2/lib/root-io");

        Files.move(rio, work.resolve("ops/v2/lib/root-io.real"));
        Files.writeString(rio, "#!/bin/bash\n" + body);
        Files.setPosixFilePermissions(rio, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    // ---- running ---------------------------------------------------------------------------------------------------------------------------

    Out controller(String zip, String sha, String... extra) throws Exception {
        return controllerAs(TIP, zip, sha, extra);
    }

    Out controllerAs(String tip, String zip, String sha, String... extra) throws Exception {
        var args = new ArrayList<String>(List.of("controller", zip, "--sha256", sha, "--tip", tip));

        args.addAll(List.of(extra));
        return run(args);
    }

    Out terms(String commit, String... extra) throws Exception {
        var args = new ArrayList<String>(List.of("terms", "--src", src.toString(), "--tip", commit));

        args.addAll(List.of(extra));
        return run(args);
    }

    Out run(List<String> args) throws Exception {
        var command = new ArrayList<String>(List.of("/usr/bin/python3", "-IS", work.resolve("ops/v2/install/entry.py").toString()));

        command.addAll(args);
        command.addAll(List.of("--root", root.toString(), "--seam-anchor", work.toString(), "--seam-uid", uid));
        return exec(command);
    }

    static Out exec(List<String> command) throws Exception {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("install-out", ".txt");

        builder.environment().put("PATH", "/usr/bin:/bin:/usr/local/bin");
        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());

        var process = builder.start();

        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("timed out: " + command);
        }

        var text = Files.readString(out);

        Files.delete(out);
        return new Out(process.exitValue(), text);
    }

    // ---- the host as the test sees it ------------------------------------------------------------------------------------------------------

    /// Every path under root as `path` or `path -> target` (a link) or `path = <sha256>` (a file) or `path/` (a directory), sorted: two snapshots are equal iff
    /// nothing changed, not even a name.
    List<String> snapshot() throws Exception {
        try (var all = Files.walk(root)) {
            var out = new ArrayList<String>();

            for (var p : (Iterable<Path>) all::iterator) {
                var rel = root.relativize(p).toString();

                if (Files.isSymbolicLink(p)) {
                    out.add(rel + " -> " + Files.readSymbolicLink(p));
                } else if (Files.isDirectory(p)) {
                    out.add(rel + "/");
                } else {
                    out.add(rel + " = " + sha(Files.readAllBytes(p)));
                }
            }
            return out.stream().sorted().collect(Collectors.toList());
        }
    }

    String mode(Path p) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS));
    }

    /// Makes every directory under work writable again, so the temporary directory can be removed (install-archive leaves a-w trees).
    void unlock() throws IOException {
        try (var all = Files.walk(work)) {
            for (var p : (Iterable<Path>) all::iterator) {
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            }
        }
    }

    // ---- the git source for terms ----------------------------------------------------------------------------------------------------------

    private void writeSource() throws Exception {
        var terms = src.resolve(TERMS_SUBDIR);

        Files.createDirectories(terms);
        Files.writeString(terms.resolve("temper-terms"), TERMS_BODY);
        Files.setPosixFilePermissions(terms.resolve("temper-terms"), PosixFilePermissions.fromString("rwxr-xr-x"));
        git("init", "-q", "-b", "main");
        git("add", ".");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "fixture");
    }

    String tip() throws Exception {
        return git("rev-parse", "HEAD").out().trim();
    }

    /// A second commit with `body` as temper-terms: returns its sha.
    String commitTerms(String body) throws Exception {
        Files.writeString(src.resolve(TERMS_SUBDIR + "/temper-terms"), body);
        git("add", ".");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "terms");
        return tip();
    }

    Out git(String... args) throws Exception {
        var command = new ArrayList<String>(List.of("git", "-C", src.toString()));

        command.addAll(List.of(args));

        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("install-git", ".txt");

        builder.environment().putAll(Map.of("PATH", "/usr/bin:/bin:/usr/local/bin", "HOME", work.toString(), "GIT_CONFIG_NOSYSTEM", "1"));
        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());

        var process = builder.start();

        process.waitFor(60, TimeUnit.SECONDS);

        var text = Files.readString(out);

        Files.delete(out);
        // root-io refuses a source with a group-writable directory (a git object directory takes the host's umask)
        try (var all = Files.walk(src)) {
            for (var p : (Iterable<Path>) all::iterator) {
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            }
        }
        return new Out(process.exitValue(), text);
    }
}

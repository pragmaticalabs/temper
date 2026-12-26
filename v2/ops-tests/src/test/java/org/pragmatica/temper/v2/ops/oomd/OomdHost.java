package org.pragmatica.temper.v2.ops.oomd;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// One fake host for `ops/v2/provision/oomd-dropins`: a temp tree whose directories are owned by the test user and mode 0755 (what root-io's
/// seam counts as root-owned), laid out as the ops tree is (`ops/provision/oomd-dropins`, `ops/lib/root-io`), a fake root (`root/`), a fake
/// `systemctl` (`bin/`) with its state as files in `fake/` and its call log `calls.log`. The program runs under root-io's own test seam, which
/// keeps O_NOFOLLOW on every step and the group/other-writable check and drops only the chain `/` -> anchor and the uid-0 requirement.
final class OomdHost {
    static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    static final Path PROGRAM = OPS.resolve("provision").resolve("oomd-dropins");
    static final Path ROOT_IO = OPS.resolve("lib").resolve("root-io");
    static final Path FAKE_SYSTEMCTL = Path.of("src", "test", "resources", "oomd-fakes", "systemctl").toAbsolutePath().normalize();

    static final String USER_ROW = "etc/systemd/system/user@.service.d/10-oomd-user-service-defaults.conf";
    static final String SLICE_ROW = "etc/systemd/system/-.slice.d/10-oomd-root-slice-defaults.conf";
    static final String MARKER_ROW = "etc/systemd/system/systemd-oomd.service.d/90-oomd-dropins-started.conf";
    static final List<String> ROWS = List.of(USER_ROW, SLICE_ROW, MARKER_ROW);
    static final String USER_TEXT = "[Service]\nManagedOOMMemoryPressure=kill\nManagedOOMMemoryPressureLimit=50%\n";
    static final String SLICE_TEXT = "[Slice]\nManagedOOMSwap=auto\n";
    static final String MARKER_TEXT = "# oomd-dropins on: systemd-oomd was inactive before; off stops it\n";

    record Outcome(int rc, String output) {}

    final Path base;

    private OomdHost(Path base) {
        this.base = base;
    }

    static OomdHost create(Path tmp) throws Exception {
        assertThat(PROGRAM).as("<<the program ops/v2/provision/oomd-dropins exists>>").isRegularFile();
        assertThat(PROGRAM).as("<<the program is executable>>").isExecutable();
        var host = new OomdHost(tmp.toRealPath());

        dir(host.base);
        for (var d : List.of("ops", "ops/provision", "ops/lib", "root", "root/etc", "root/etc/systemd", "root/etc/systemd/system", "bin", "fake", "decoy")) {
            dir(host.base.resolve(d));
        }
        copyExec(PROGRAM, host.base.resolve("ops/provision/oomd-dropins"));
        copyExec(ROOT_IO, host.base.resolve("ops/lib/root-io"));
        copyExec(FAKE_SYSTEMCTL, host.base.resolve("bin/systemctl"));
        Files.createFile(host.log());
        return host;
    }

    Path root() { return base.resolve("root"); }

    Path log() { return base.resolve("calls.log"); }

    Path decoy() { return base.resolve("decoy"); }

    /// A fake systemctl state flag: pkg (the package is installed), active (oomd runs), fail-reload, fail-start, fail-stop, hang-reload.
    void flag(String name) throws IOException {
        Files.writeString(base.resolve("fake").resolve(name), "");
    }

    boolean flagged(String name) { return Files.exists(base.resolve("fake").resolve(name)); }

    Outcome run(String... args) throws Exception {
        var process = start(args);
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("timed out: " + output);
        }
        return new Outcome(process.exitValue(), output);
    }

    Process start(String... args) throws Exception {
        var command = new ArrayList<String>();

        command.add(base.resolve("ops/provision/oomd-dropins").toString());
        command.addAll(List.of(args));
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var env = builder.environment();

        env.put("HOME", base.toString());
        env.put("PATH", "/usr/bin:/bin");
        env.put("OOMD_ANCHOR", base.toString());
        env.put("OOMD_SEAM_UID", String.valueOf(Files.getAttribute(base, "unix:uid")));
        env.put("OOMD_ROOT", root().toString());
        env.put("OOMD_BIN", base.resolve("bin").toString());
        builder.redirectErrorStream(true);
        return HermeticProcess.start(builder);
    }

    /// Every systemctl call so far, one per line, in order.
    List<String> calls() throws IOException {
        return Files.readAllLines(log());
    }

    /// Calls that change the host (everything but the reads).
    List<String> acts() throws IOException {
        return calls().stream().filter(c -> !c.startsWith("list-unit-files") && !c.startsWith("is-active") && !c.startsWith("show ")).toList();
    }

    void put(String relative, String content) throws IOException {
        var file = root().resolve(relative);

        for (var d = file.getParent(); !d.equals(root()); d = d.getParent()) {
            if (!Files.exists(d)) {
                dir(d);
            }
        }
        Files.writeString(file, content);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
    }

    String get(String relative) throws IOException { return Files.readString(root().resolve(relative)); }

    boolean has(String relative) { return Files.exists(root().resolve(relative), java.nio.file.LinkOption.NOFOLLOW_LINKS); }

    /// Every regular file of the fake root as path -> content.
    Map<String, String> files() throws IOException {
        var out = new TreeMap<String, String>();

        try (Stream<Path> walk = Files.walk(root())) {
            for (var p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                out.put(root().relativize(p).toString(), Files.readString(p));
            }
        }
        return out;
    }

    /// Every regular file of `dir` (the decoy, outside the root), by name.
    List<String> names(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString()).sorted().toList();
        }
    }

    static Path dir(Path path) throws IOException {
        Files.createDirectories(path);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }

    private static void copyExec(Path from, Path to) throws IOException {
        Files.copy(from, to);
        Files.setPosixFilePermissions(to, PosixFilePermissions.fromString("rwxr-xr-x"));
    }
}

package org.pragmatica.temper.v2.ops.update;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// One fake host for `ops/v2/install/temper-update` (src/test/resources/update/mkroot.sh): a fake `/` (`root`), fake tools, a "GitHub" remote with main = base <- main and a
/// side branch, and switches in `state/`. The test user stands in for uid 0 through the script's seam (honoured only when euid != 0), so "foreign" is a path pattern in
/// seam.json. Nothing here is root and nothing touches a real account.
final class UpdateFixture {
    static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    static final Path SCRIPT = OPS.resolve("install").resolve("temper-update");
    static final Path MKROOT = Path.of("src", "test", "resources", "update", "mkroot.sh").toAbsolutePath();
    static final String FIXED_PATH = "/usr/sbin:/usr/bin:/sbin:/bin";
    static final String ENTRY = "usr/local/lib/temper-v2/install/temper-update";

    record Outcome(int rc, String out) {}

    final Path dir;
    final Path root;
    final Path state;
    final Map<String, String> shas = new HashMap<>();

    UpdateFixture(Path dir, boolean premirror) throws Exception {
        this.dir = dir;
        this.root = dir.resolve("root");
        this.state = dir.resolve("state");

        var args = new ArrayList<>(List.of("bash", MKROOT.toString(), dir.toString(), SCRIPT.toString()));

        if (premirror) {
            args.add("premirror");
        }
        var p = HermeticProcess.start(HermeticProcess.builder(args).redirectErrorStream(true));
        var out = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor(120, TimeUnit.SECONDS)).as("<<mkroot finished>>").isTrue();
        assertThat(p.exitValue()).as("<<mkroot rc>> %s", out).isZero();

        for (var line : Files.readAllLines(dir.resolve("shas"))) {
            shas.put(line.split("=")[0], line.split("=")[1]);
        }
    }

    String main() {
        return shas.get("main");
    }

    Path entry() {
        return root.resolve(ENTRY);
    }

    Outcome run(String... args) throws Exception {
        return runAs(entry(), Map.of(), args);
    }

    Outcome runWithEnv(Map<String, String> extra, String... args) throws Exception {
        return runAs(entry(), extra, args);
    }

    Outcome runAs(Path script, Map<String, String> extra, String... args) throws Exception {
        var p = start(script, extra, args);
        var out = new String(p.getInputStream().readAllBytes());

        assertThat(p.waitFor(180, TimeUnit.SECONDS)).as("<<temper-update finished>> %s", out).isTrue();
        return new Outcome(p.exitValue(), out);
    }

    Process start(Path script, Map<String, String> extra, String... args) throws IOException {
        var env = new HashMap<String, String>();

        env.put("PATH", FIXED_PATH);
        env.put("SUDO_USER", "siy");
        env.put("TEMPER_UPDATE_SEAM", dir.resolve("seam.json").toString());
        env.putAll(extra);

        var argv = new ArrayList<String>(List.of("/usr/bin/python3", "-I", script.toString()));

        argv.addAll(Arrays.asList(args));
        var builder = HermeticProcess.cleared(new ProcessBuilder(argv));

        builder.environment().putAll(env);
        return HermeticProcess.start(builder.redirectErrorStream(true));
    }

    /// the seam's foreign patterns (host paths, fnmatch): everything they match is treated as owned by someone other than the trusted uid
    void foreign(String... patterns) throws IOException {
        var seam = Files.readString(dir.resolve("seam.json"));
        var list = Stream.of(patterns).map(p -> "\"" + p + "\"").collect(Collectors.joining(", "));

        Files.writeString(dir.resolve("seam.json"), seam.replaceFirst("\"foreign\": \\[[^]]*]", "\"foreign\": [" + list + "]"));
    }

    /// the test JVM's umask may be 002: STATE, which a test creates by planting something below it, is made root-looking (755) as the real one is
    void trustState() throws IOException {
        Files.setPosixFilePermissions(root.resolve("var/lib/temper-update"), java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /// a ticket directory of the temper account's book, `~/.temper/tickets/<id>/`, holding the named (empty) files
    void ticket(String id, String... files) throws IOException {
        var dir = root.resolve("home/temper/.temper/tickets").resolve(id);

        Files.createDirectories(dir);
        for (var f : files) {
            Files.writeString(dir.resolve(f), "");
        }
    }

    void on(String switchName) throws IOException {
        Files.writeString(state.resolve(switchName), "1\n");
    }

    void put(String switchName, String value) throws IOException {
        Files.writeString(state.resolve(switchName), value + "\n");
    }

    String log(String name) throws IOException {
        var f = state.resolve(name);

        return Files.exists(f) ? Files.readString(f) : "";
    }

    List<String> passwd() throws IOException {
        return Files.readAllLines(root.resolve("etc/passwd"));
    }

    List<String> buildUsers() throws IOException {
        return passwd().stream().filter(l -> l.startsWith("tupd-")).toList();
    }

    Path hostPath(String path) {
        return root.resolve(path.substring(1));
    }

    void chmod(String hostPath, String perms) throws IOException {
        Files.setPosixFilePermissions(hostPath(hostPath), java.nio.file.attribute.PosixFilePermissions.fromString(perms));
    }

    void addMode(Path path, PosixFilePermission... add) throws IOException {
        var now = new java.util.HashSet<>(Files.getPosixFilePermissions(path));

        now.addAll(List.of(add));
        Files.setPosixFilePermissions(path, now);
    }

    /// what the build ran as and with, the fake maven's log lines
    List<String> mvnLines(String prefix) throws IOException {
        return log("mvn.log").lines().filter(l -> l.startsWith(prefix)).toList();
    }

    List<Path> workEntries() throws IOException {
        var work = root.resolve("var/lib/temper-update/work");

        if (!Files.exists(work)) {
            return List.of();
        }
        try (var s = Files.list(work)) {
            return s.toList();
        }
    }
}

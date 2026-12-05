package org.pragmatica.temper.dist.gate;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.pragmatica.temper.testsupport.HermeticProcess;


/// A fixture host for `ops/v2/gate/temper-gate`'s check form: a fake `/proc`, `/sys/fs/cgroup`, `/etc/temper` with its
/// ledger, `/etc/login.defs` and a fake `systemctl`, all under one directory. The seam (design 13.4.4: the repository's
/// `GateCheckTest` calls the evaluator in-process with fixture inputs): `gate_harness.py` imports the installed file by path
/// and calls its `main` with an `Env` naming this root, this `systemctl`, the owner the files must have (the test's own
/// uid when `ownedByRoot` holds, any other uid when not: a test cannot chown to root) and the gate's own pid.
final class GateFixture {
    static final Path GATE = Path.of("..", "ops", "v2", "gate", "temper-gate").toAbsolutePath().normalize();

    static final Path HARNESS = Path.of("src", "test", "resources", "gate", "gate_harness.py").toAbsolutePath();

    static final long NOW_TICKS = 100_000L * 100;
    static final int GATE_PID = 4000;
    static final String CID = "a".repeat(64);
    static final String CID2 = "b".repeat(64);

    /// `<block> <v2 alias> <v2 uid>`, one line per block (bigbang-plan section 4: no v1 column).
    /// The terms file (A-G4): a gate input the gate hashes and never parses (B2).
    static final String TERMS = "memtotal 16000000000\n";

    static final String HOSTS_MAP = "cloudbb-10 cloudbb-10-temper temper\n";

    /// One block per row, the rows file's own syntax (see host-gates.rows): three reaching rows with the design's N(a)
    /// shapes, a capped row with a gate act (no check-form condition), a confined row (no gate act) and a read row.
    static final String ROWS = """
            # fixture rows
            id: reboot
            kind: reaching
            act: gate /usr/bin/systemctl reboot | target: the host

            id: login-cap-oom
            kind: reaching
            act: gate /usr/bin/systemctl set-property user.slice MemoryMax={bytes} | target: the host

            id: C7
            kind: reaching
            act: gate /usr/bin/systemctl --user -M {pid}@ stop x | target: the host
            act: gate /usr/bin/systemctl stop systemd-oomd | target: the host

            id: system-cap-oom
            kind: reaching
            act: gate /usr/bin/systemctl set-property system.slice MemoryMax={bytes} | target: the host

            id: seed-host
            kind: capped
            act: gate /usr/local/lib/temper-v2/gate/seed-host apply | target: the host

            id: C1
            kind: confined
            act: confined `systemd-run --user -p MemoryMax=256M` | boundary: own user manager

            id: drift-read
            kind: read
            act: gate /usr/local/lib/temper-v2/gate/drift-read | target: the host
            """;

    final Path root;
    boolean ownedByRoot = true;
    int selfPid = GATE_PID;

    GateFixture(Path root) throws IOException {
        this.root = root;
        Files.createDirectories(root.resolve("etc/temper"));
        Files.createDirectories(root.resolve("proc"));
        Files.createDirectories(root.resolve("units"));
        write("proc/uptime", "100000.00 90000.00\n");
        write("etc/login.defs", "UID_MIN\t\t\t 1000\n");
        cgroup("/");
        write("etc/temper/host-gates.rows", ROWS);
        write("etc/temper/standing", "");
        write("etc/temper/hosts.map", HOSTS_MAP);
        write("etc/temper/terms", TERMS);
        systemctl("[ -f \"$ROOT/units/$uid/$unit\" ] && cat \"$ROOT/units/$uid/$unit\" && exit 0\nexit 1\n");
    }

    GateFixture installed() throws IOException {
        return install("first-act");
    }

    /// An install act: the bytes on disk and one appended ledger line `<UTC> <act> <md5 rows> <md5 standing> <md5 hosts.map> <md5 terms> <rev> <sha>` (exactly eight single-space fields, C-LEDGER-FORM; the act is one token, the sha 40 lowercase hex).
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    GateFixture install(String act) throws IOException {
        var line = "2026-12-04T00:00:00Z %s %s %s %s %s rev0 %s\n".formatted(act,
                                                                            md5("host-gates.rows"),
                                                                            md5("standing"),
                                                                            md5("hosts.map"),
                                                                            md5("terms"),
                                                                            SHA);
        var ledger = root.resolve("etc/temper/ledger");

        Files.writeString(ledger,
                          (Files.exists(ledger)
                           ? Files.readString(ledger)
                           : "") + line);
        Files.setPosixFilePermissions(ledger, PosixFilePermissions.fromString("rw-r--r--"));

        return this;
    }

    GateFixture write(String relative, String text) throws IOException {
        var file = root.resolve(relative);

        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        // the host's umask may be 002: the gate refuses group-writable inputs (86)
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        return this;
    }

    /// The bytes as given (no text encoding), mode 0644.
    GateFixture writeBytes(String relative, byte[] bytes) throws IOException {
        var file = root.resolve(relative);

        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        return this;
    }

    GateFixture standing(String text) throws IOException {
        return write("etc/temper/standing", text);
    }

    /// A cgroup directory with an empty `cgroup.procs`, ancestors included.
    GateFixture cgroup(String path) throws IOException {
        var dir = root.resolve("sys/fs/cgroup" + (path.equals("/")
                                                  ? ""
                                                  : path));

        for (var d = dir; d.startsWith(root.resolve("sys/fs/cgroup")); d = d.getParent()) {
            Files.createDirectories(d);
            if (!Files.exists(d.resolve("cgroup.procs"))) Files.writeString(d.resolve("cgroup.procs"), "");
        }

        return this;
    }

    /// A process in a cgroup. `ageSeconds` is how long it has run at the fixture's `now`.
    GateFixture process(int pid, int uid, int ppid, String cgroup, String comm, int ageSeconds) throws IOException {
        cgroup(cgroup);
        var procs = root.resolve("sys/fs/cgroup" + (cgroup.equals("/")
                                                    ? ""
                                                    : cgroup) + "/cgroup.procs");

        Files.writeString(procs, Files.readString(procs) + pid + "\n");
        write("proc/%d/status".formatted(pid), "Name:\t%s\nUid:\t%d\t%d\t%d\t%d\n".formatted(comm, uid, uid, uid, uid));
        var start = NOW_TICKS - ageSeconds * 100L;

        return write("proc/%d/stat".formatted(pid),
                     "%d (%s) S %d 0 0 0 0 0 0 0 0 0 0 0 0 0 20 0 1 0 %d 0\n".formatted(pid, comm, ppid, start));
    }

    GateFixture process(int pid, int uid, String cgroup, String comm) throws IOException {
        return process(pid, uid, 1, cgroup, comm, 5000);
    }

    /// What the fake `systemctl --machine=<uid>@ --user show --value <unit>` prints.
    GateFixture unit(int uid, String unit, String fragmentPath) throws IOException {
        return write("units/%d/%s".formatted(uid, unit), fragmentPath + "\n");
    }

    /// The fake `systemctl`: logs its call, then runs `body` with `$uid` (from `--machine=<uid>@`) and `$unit` (the last argument).
    GateFixture systemctl(String body) throws IOException {
        var script = root.resolve("systemctl");

        Files.writeString(script,
                          "#!/bin/bash\nROOT=%s\necho \"$*\" >> \"$ROOT/systemctl.calls\"\nuid=${1#--machine=}\nuid=${uid%%@}\nunit=\"${@: -1}\"\n%s".formatted(root,
                                                                                                                                                                body));
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));

        return this;
    }

    String systemctlCalls() throws IOException {
        var log = root.resolve("systemctl.calls");

        return Files.exists(log)
               ? Files.readString(log)
               : "";
    }

    record Result(int rc, String out, String err) {}

    /// The check form through the harness, over this root.
    Result run(String... gateArgs) throws IOException, InterruptedException {
        return exec(gateArgs, GATE);
    }

    Result exec(String[] gateArgs, Path gate) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("python3",
                                              "-I",
                                              HARNESS.toString(),
                                              gate.toString(),
                                              root.toString(),
                                              root.resolve("systemctl").toString(),
                                              Integer.toString(selfPid),
                                              ownedByRoot
                                              ? "root-as-self"
                                              : "other"));

        command.addAll(List.of(gateArgs));

        return launch(command);
    }

    /// A race the fixture tree cannot produce (see `gate_races.py`): the gate's reader with one os call patched to fail.
    Result races(String raceCase) throws IOException, InterruptedException {
        var races = HARNESS.resolveSibling("gate_races.py");

        return launch(List.of("python3", "-I", races.toString(), GATE.toString(), root.toString(), raceCase));
    }

    /// The installed file itself, with no seam: what a caller on a host gets.
    static Result runInstalled(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("python3", "-I", "-S", GATE.toString()));

        command.addAll(List.of(args));

        return launch(command);
    }

    /// The installed file with `stdin` as its standard input, closed after the bytes. A gate that reads past them would wait for
    /// more, so a case that must not read stdin passes `null`: the pipe stays open and never closes, and a read blocks until
    /// [#launch] times the case out.
    static Result runInstalledWithStdin(byte[] stdin, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("python3", "-I", "-S", GATE.toString()));

        command.addAll(List.of(args));

        return launch(command, stdin);
    }

    static Result launch(List<String> command) throws IOException, InterruptedException {
        return launch(command, null);
    }

    static Result launch(List<String> command, byte[] stdin) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));

        builder.environment().put("PATH", "/usr/bin:/bin");
        var out = Files.createTempFile("gate-out", ".txt");
        var err = Files.createTempFile("gate-err", ".txt");

        builder.redirectOutput(out.toFile());
        builder.redirectError(err.toFile());
        var process = builder.start();

        if (stdin != null) {
            try (var in = process.getOutputStream()) {
                in.write(stdin);
            } catch (IOException e) {
                // the gate refused and exited before reading all of it: the exit code says which
            }
        }

        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();

            throw new AssertionError("timed out: " + command);
        }

        try {
            return new Result(process.exitValue(), Files.readString(out), Files.readString(err));
        } finally {
            Files.deleteIfExists(out);
            Files.deleteIfExists(err);
        }
    }

    private String md5(String name) throws IOException {
        try {
            var digest = MessageDigest.getInstance("MD5").digest(Files.readAllBytes(root.resolve("etc/temper/" + name)));

            return "%032x".formatted(new BigInteger(1, digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

package org.pragmatica.temper.v2.ops.gate;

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

import org.pragmatica.temper.v2.ops.HermeticProcess;


/// A fixture host for `ops/v2/gate/temper-gate`'s check form: `/etc/temper` with its ledger and a fake
/// `systemctl`, all under one directory (the tests add `/etc/passwd`, `/proc/1/limits` and a cgroup `memory.max` as they need them). The seam (design 13.4.4: the repository's
/// `GateCheckTest` calls the evaluator in-process with fixture inputs): `gate_harness.py` imports the installed file by path
/// and calls its `main` with an `Env` naming this root, this `systemctl`, the owner the files must have (the test's own
/// uid when `ownedByRoot` holds, any other uid when not: a test cannot chown to root) and the gate's own pid.
public final class GateFixture {
    static final Path GATE = Path.of("..", "..", "ops", "v2", "gate", "temper-gate").toAbsolutePath().normalize();
    /// The lib source the gate loads (C-V2-LAYOUT: `<prefix>/gate/lib/ledger_form.py`, where drift-read reads the same file).
    static final Path LEDGER_FORM = GATE.resolveSibling("lib").resolve("ledger_form.py");

    static final Path HARNESS = Path.of("src", "test", "resources", "gate", "gate_harness.py").toAbsolutePath();

    static final int GATE_PID = 4000;

    /// The terms file (A-G4): a gate input the gate hashes and never parses (B2).
    static final String TERMS = "memtotal 16000000000\n";

    /// One block per row, the rows file's own syntax (see host-gates.rows): three reaching rows with the design's N(a)
    /// shapes, a capped row with a gate act (no check-form condition), a confined row (no gate act) and a read row.
    static final String ROWS = """
            # fixture rows
            id: reboot
            kind: reaching
            act: gate /usr/bin/systemctl reboot | target: the host

            id: login-cap-oom
            kind: reaching
            act: gate /usr/bin/systemctl set-property user.slice MemoryMax {bytes} | target: the host

            id: C7
            kind: reaching
            act: gate /usr/bin/systemctl --user -M {cid} stop x | target: the host
            act: gate /usr/bin/systemctl stop systemd-oomd | target: the host

            id: system-cap-oom
            kind: reaching
            act: gate /usr/bin/systemctl set-property system.slice MemoryMax {bytes} | target: the host

            id: capped-row
            kind: capped
            act: gate /usr/local/lib/temper-v2/gate/capped-row apply | target: the host

            id: C1
            kind: confined
            act: confined `systemd-run --user -p MemoryMax=256M` | boundary: own user manager

            id: drift-read
            kind: read
            act: gate /usr/local/lib/temper-v2/gate/drift-read | target: the host
            """;

    final Path root;
    boolean ownedByRoot = true;
    /// The gate's `lib/` and its source are owned by root (the test's own uid stands for it); false models a lib the gate's owner check must refuse.
    boolean libOwnedByRoot = true;
    int selfPid = GATE_PID;

    /// The gate tree this fixture runs: the install prefix `<root>/opt/gate-tree` holding `gate/temper-gate` and `gate/lib/ledger_form.py` (the repo's ops/v2 layout, C-V2-LAYOUT), modes 0755 / 0644
    /// whatever the checkout's umask was, so a test changes one mode and nothing else.
    final Path gateTree;

    public GateFixture(Path root) throws IOException {
        this.root = root;
        this.gateTree = root.resolve("opt").resolve("gate-tree");
        installGateTree();
        Files.createDirectories(root.resolve("etc/temper"));
        write("etc/temper/host-gates.rows", ROWS);
        write("etc/temper/terms", TERMS);
        systemctl("exit 1\n");
    }

    private void installGateTree() throws IOException {
        var lib = gateTree.resolve("gate").resolve("lib");

        Files.createDirectories(lib);
        Files.createDirectories(gateTree.resolve("gate"));
        Files.setPosixFilePermissions(gateTree.getParent(), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.copy(GATE, gateTree.resolve("gate").resolve("temper-gate"));
        Files.copy(LEDGER_FORM, lib.resolve("ledger_form.py"));
        Files.setPosixFilePermissions(gateTree.resolve("gate"), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(gateTree.resolve("gate").resolve("temper-gate"), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(lib.resolve("ledger_form.py"), PosixFilePermissions.fromString("rw-r--r--"));
        Files.setPosixFilePermissions(lib, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(gateTree, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /// This fixture's copy of the installed gate.
    Path gate() {
        return gateTree.resolve("gate").resolve("temper-gate");
    }

    /// The `gate/lib/` directory of this fixture's prefix (beside its gate).
    Path lib() {
        return gateTree.resolve("gate").resolve("lib");
    }

    GateFixture installed() throws IOException {
        return install("first-act");
    }

    /// An install act: the bytes on disk and one appended ledger line `<UTC> <act> <md5 rows> <md5 terms> <rev> <sha>` (exactly six single-space fields, C-LEDGER-FORM; the act is one token, the sha 40 lowercase hex).
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    GateFixture install(String act) throws IOException {
        var line = "2026-12-04T00:00:00Z %s %s %s rev0 %s\n".formatted(act, rowsDigest(), md5("terms"), SHA);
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
    public GateFixture writeBytes(String relative, byte[] bytes) throws IOException {
        var file = root.resolve(relative);

        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        return this;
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

    /// The fake `systemctl`: logs its call, then runs `body` with `$unit` (the last argument).
    GateFixture systemctl(String body) throws IOException {
        var script = root.resolve("systemctl");

        Files.writeString(script,
                          "#!/bin/bash\nROOT=%s\necho \"$*\" >> \"$ROOT/systemctl.calls\"\nunit=\"${@: -1}\"\n%s".formatted(root,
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

    public record Result(int rc, String out, String err) {}

    /// The check form through the harness, over this root.
    public Result run(String... gateArgs) throws IOException, InterruptedException {
        return exec(gateArgs, gate());
    }

    Result exec(String[] gateArgs, Path gate) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("python3",
                                              "-I",
                                              HARNESS.toString(),
                                              gate.toString(),
                                              root.toString(),
                                              root.resolve("systemctl").toString(),
                                              Integer.toString(selfPid),
                                              ownerMode()));

        command.addAll(List.of(gateArgs));

        return launch(command);
    }

    /// The harness's owner argument: `other` for every input and the lib, `other-lib` for the lib alone, else the fixture's own ids.
    String ownerMode() {
        return !ownedByRoot
               ? "other"
               : !libOwnedByRoot
                 ? "other-lib"
                 : "root-as-self";
    }

    /// The check form through the harness with the standard streams in `closed` (any of `0`, `1`, `2`) closed before the harness starts.
    Result runWithClosed(String closed, String... gateArgs) throws IOException, InterruptedException {
        var inner = new ArrayList<>(List.of("python3",
                                            "-I",
                                            HARNESS.toString(),
                                            gate().toString(),
                                            root.toString(),
                                            root.resolve("systemctl").toString(),
                                            Integer.toString(selfPid),
                                            ownerMode()));

        inner.addAll(List.of(gateArgs));

        return launchClosed(closed, inner);
    }

    /// `command` through `sh -c 'exec "$@" <redirections>'`: the named descriptors are closed in the process that runs it (a `ProcessBuilder` cannot close one).
    static Result launchClosed(String closed, List<String> command) throws IOException, InterruptedException {
        var redirections = closed.chars().mapToObj(c -> c == '0'
                                                                    ? "0<&-"
                                                                    : (char) c + ">&-").collect(java.util.stream.Collectors.joining(" "));
        var wrapped = new ArrayList<>(List.of("sh", "-c", "exec \"$@\" " + redirections, "sh"));

        wrapped.addAll(command);

        return launch(wrapped);
    }

    /// A race the fixture tree cannot produce (see `gate_races.py`): the gate's reader with one os call patched to fail.
    Result races(String raceCase) throws IOException, InterruptedException {
        var races = HARNESS.resolveSibling("gate_races.py");

        return launch(List.of("python3", "-I", races.toString(), gate().toString(), root.toString(), raceCase));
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
        var process = HermeticProcess.start(builder);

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

    /// Field 3 by C-SWITCH-R10c1, written here apart from ledger_form.rows_digest: md5 of the rows when /etc/temper/exceptions is absent or empty, else
    /// md5(rows + "\0temper-exceptions\0" + exceptions).
    String rowsDigest() throws IOException {
        var exceptions = root.resolve("etc/temper/exceptions");
        var rows = Files.readAllBytes(root.resolve("etc/temper/host-gates.rows"));

        if (!Files.exists(exceptions) || Files.size(exceptions) == 0) {
            return md5Of(rows);
        }
        var out = new java.io.ByteArrayOutputStream();

        out.write(rows);
        out.write("\0temper-exceptions\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write(Files.readAllBytes(exceptions));
        return md5Of(out.toByteArray());
    }

    private String md5(String name) throws IOException {
        return md5Of(Files.readAllBytes(root.resolve("etc/temper/" + name)));
    }

    private static String md5Of(byte[] bytes) {
        try {
            var digest = MessageDigest.getInstance("MD5").digest(bytes);

            return "%032x".formatted(new BigInteger(1, digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

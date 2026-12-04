package org.pragmatica.temper.dist.provision;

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

import org.pragmatica.temper.testsupport.HermeticProcess;


/// A fake root for `temper-provision`: `root/` is the host's `/`, `tools/` holds fake `getent`, `useradd`, `apt-get` and the rest
/// (each acts on `$PROVISION_ROOT` and appends to `trace.log` OUTSIDE the root, so a refusal can be shown to leave the root
/// byte-identical), `src/` is a one-commit git checkout holding G1-G4's installed files as stand-ins.
/// Every fake tool prints the flags the real one has under `--help`; `without(tool, flag)` removes one, to test the preflight.
final class ProvisionFixture {
    static final Path SCRIPT = Path.of("..", "ops", "v2", "provision", "temper-provision").toAbsolutePath().normalize();
    static final String DIGEST = "ab".repeat(32);
    static final String Q0 = "8G";
    static final String KEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAItemperlogin temper-session";

    record Out(int rc, String out) {}

    final Path work;
    final Path root;
    final Path tools;
    final Path src;
    final Path key;
    final Path trace;
    private final Map<String, String> helpFlags = new TreeMap<>(Map.of("useradd", "--create-home --shell --comment --password --system --no-create-home",
                                                                       "usermod", "--add-subuids --add-subgids",
                                                                       "visudo", "--check --file",
                                                                       "loginctl", "enable-linger",
                                                                       "apt-get", "-y",
                                                                       "systemctl", "daemon-reload",
                                                                       "dpkg-query", "--show"));

    ProvisionFixture(Path work) throws IOException, InterruptedException {
        this.work = work;
        this.root = work.resolve("root");
        this.tools = work.resolve("tools");
        this.src = work.resolve("src");
        this.key = work.resolve("login.pub");
        this.trace = work.resolve("trace.log");
        Files.createDirectories(root.resolve("etc"));
        Files.createDirectories(root.resolve("usr/local/sbin"));
        Files.createDirectories(tools);
        Files.writeString(root.resolve("etc/passwd"), "root:x:0:0:root:/root:/bin/bash\n");
        Files.writeString(root.resolve("etc/shadow"), "root:*:19000:0:99999:7:::\n");
        Files.writeString(key, KEY + "\n");
        Files.writeString(trace, "");
        writeSource();
        writeSeedHost();
    }

    ProvisionFixture without(String tool, String flag) {
        helpFlags.compute(tool, (k, v) -> v.replace(flag, "").trim());

        return this;
    }

    private void writeSource() throws IOException, InterruptedException {
        var gate = src.resolve("ops/v2/gate");

        Files.createDirectories(gate.resolve("lib"));
        Files.createDirectories(gate.resolve("rows"));
        Files.writeString(gate.resolve("temper-gate"), "#!/usr/bin/python3 -IS\n# the broker, stand-in\n");
        Files.writeString(gate.resolve("lib/drift-read"), "#!/usr/bin/python3 -IS\n# drift-read, stand-in\n");
        Files.writeString(gate.resolve("lib/controller-hosts"), "#!/usr/bin/python3 -IS\n# controller-hosts, stand-in\n");
        Files.writeString(gate.resolve("rows/host-gates.rows"),
                          "# rows <T> <A> <D>\nid: c1\nact: gate /usr/bin/docker run busybox@sha256:<D> | target: uid <T>\n");
        Files.writeString(gate.resolve("rows/hosts.map"), "cloudbb-11 cloudbb-11 temper-login cloudbb-11-temper temper\n");
        git("init", "-q", "-b", "main");
        git("add", ".");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "fixture");
    }

    String tip() throws IOException, InterruptedException {
        return git("rev-parse", "HEAD").out().trim();
    }

    private Out git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", src.toString()));

        command.addAll(List.of(args));

        return run(command, Map.of("PATH", "/usr/bin:/bin", "HOME", work.toString(), "GIT_CONFIG_NOSYSTEM", "1"));
    }

    private void writeSeedHost() throws IOException {
        var seed = root.resolve("usr/local/sbin/seed-host");

        Files.writeString(seed, """
                #!/bin/bash
                echo "seed-host $*" >> "$(dirname "$PROVISION_ROOT")/trace.log"
                echo "2026-01-01T00:00:00Z seed-host x y z r s" >> "$PROVISION_ROOT/etc/temper/ledger"
                """);
        Files.setPosixFilePermissions(seed, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    void removeSeedHost() throws IOException {
        Files.delete(root.resolve("usr/local/sbin/seed-host"));
    }

    void writeTools() throws IOException {
        var realGit = Stream.of("/usr/bin/git", "/bin/git", "/usr/local/bin/git").filter(p -> Files.isExecutable(Path.of(p))).findFirst().orElse("/usr/bin/git");

        tool("git", "exec " + realGit + " \"$@\"\n");
        tool("getent", """
                db=$1; name=$2
                case $db in passwd|shadow) ;; *) exit 1;; esac
                line=$(grep "^$name:" "$PROVISION_ROOT/etc/$db" 2>/dev/null | head -1)
                [ -n "$line" ] || exit 2
                echo "$line"
                """);
        tool("dpkg-query", helpCase("dpkg-query") + """
                shift 2
                for p in "$@"; do
                  if grep -qx "$p" "$PROVISION_ROOT/var/lib/fake-dpkg" 2>/dev/null; then echo ii; else echo un; fi
                done
                """);
        tool("apt-get", helpCase("apt-get") + """
                echo "apt-get $*" >> "$TRACE"
                [ "$1" = install ] || exit 1
                shift; shift
                mkdir -p "$PROVISION_ROOT/var/lib"
                for p in "$@"; do echo "$p" >> "$PROVISION_ROOT/var/lib/fake-dpkg"; done
                """);
        tool("useradd", helpCase("useradd") + """
                create_home=0; system=0; shell=; comment=; pw=
                while [ $# -gt 1 ]; do
                  case $1 in
                    --create-home) create_home=1; shift;;
                    --system) system=1; shift;;
                    --no-create-home) shift;;
                    --shell) shell=$2; shift 2;;
                    --comment) comment=$2; shift 2;;
                    --password) pw=$2; shift 2;;
                    *) echo "useradd: bad flag $1" >&2; exit 2;;
                  esac
                done
                name=$1
                grep -q "^$name:" "$PROVISION_ROOT/etc/passwd" && { echo "exists" >&2; exit 9; }
                n=$(wc -l < "$PROVISION_ROOT/etc/passwd")
                if [ $system = 1 ]; then uid=$((900 + n)); else uid=$((1000 + n)); fi
                echo "$name:x:$uid:$uid:$comment:/home/$name:$shell" >> "$PROVISION_ROOT/etc/passwd"
                echo "$name:$pw:19000:0:99999:7:::" >> "$PROVISION_ROOT/etc/shadow"
                [ $create_home = 1 ] && mkdir -p "$PROVISION_ROOT/home/$name"
                echo "useradd $name" >> "$TRACE"
                """);
        tool("usermod", helpCase("usermod") + """
                name=${@: -1}
                grep -q "^$name:" "$PROVISION_ROOT/etc/passwd" || { echo "no user" >&2; exit 6; }
                echo "$name:100000:65536" >> "$PROVISION_ROOT/etc/subuid"
                echo "$name:100000:65536" >> "$PROVISION_ROOT/etc/subgid"
                echo "usermod $name" >> "$TRACE"
                """);
        tool("loginctl", helpCase("loginctl") + """
                [ "$1" = enable-linger ] || exit 1
                grep -q "^$2:" "$PROVISION_ROOT/etc/passwd" || { echo "no user" >&2; exit 1; }
                mkdir -p "$PROVISION_ROOT/var/lib/systemd/linger"
                : > "$PROVISION_ROOT/var/lib/systemd/linger/$2"
                echo "loginctl $*" >> "$TRACE"
                """);
        tool("visudo", helpCase("visudo") + """
                f=$3
                if [ -e "$PROVISION_ROOT/etc/sudoers.d/temper-gate" ]; then fin=final-present; else fin=final-absent; fi
                echo "visudo $fin" >> "$TRACE"
                [ -e "$WORK/visudo.reject" ] && exit 1
                [ -f "$f" ] || exit 1
                grep -q aether "$f" && exit 1
                exit 0
                """);
        tool("systemctl", helpCase("systemctl") + """
                echo "systemctl $*" >> "$TRACE"
                """);
        tool("chown", """
                u=${1%%:*}
                [ -e "$WORK/chown.reject" ] && { echo "chown refused" >&2; exit 1; }
                grep -q "^$u:" "$PROVISION_ROOT/etc/passwd" || { echo "no user $u" >&2; exit 1; }
                echo "chown $*" >> "$TRACE"
                """);
    }

    private String helpCase(String tool) {
        return "case $1 in --help) echo \"" + helpFlags.get(tool) + "\"; exit 0;; esac\n";
    }

    private void tool(String name, String body) throws IOException {
        var p = tools.resolve(name);

        Files.writeString(p, "#!/bin/bash\nTRACE=\"$(dirname \"$PROVISION_ROOT\")/trace.log\"; WORK=\"$(dirname \"$PROVISION_ROOT\")\"\n" + body);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    void plant(String relative, String content) throws IOException {
        var p = root.resolve(relative);

        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    void appendPasswd(String line) throws IOException {
        Files.writeString(root.resolve("etc/passwd"), line + "\n", java.nio.file.StandardOpenOption.APPEND);
    }

    void flag(String name) throws IOException {
        Files.writeString(work.resolve(name), "");
    }

    void unflag(String name) throws IOException {
        Files.deleteIfExists(work.resolve(name));
    }

    String traceText() throws IOException {
        return Files.readString(trace);
    }

    /// Every file, directory and link under the root with its type, mode and bytes: two equal snapshots are a byte-identical root.
    Map<String, String> snapshot() throws IOException {
        var m = new TreeMap<String, String>();

        try (var s = Files.walk(root)) {
            for (var p : (Iterable<Path>) s::iterator) {
                var rel = root.relativize(p).toString();

                if (Files.isSymbolicLink(p)) {
                    m.put(rel, "link " + Files.readSymbolicLink(p));
                } else if (Files.isDirectory(p)) {
                    m.put(rel, "dir " + PosixFilePermissions.toString(Files.getPosixFilePermissions(p)));
                } else {
                    m.put(rel, "file " + PosixFilePermissions.toString(Files.getPosixFilePermissions(p)) + " " + Files.readString(p));
                }
            }
        }

        return m;
    }

    Out provision(Path script, String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(script.toString(), "--src", src.toString(), "--q0", Q0, "--digest", DIGEST, "--login-key",
                                                    key.toString(), "--root", root.toString(), "--tools", tools.toString()));

        command.addAll(List.of(extra));

        return run(command, Map.of());
    }

    Out raw(Path script, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(script.toString()));

        command.addAll(List.of(args));

        return run(command, Map.of());
    }

    Out dry(Path script) throws IOException, InterruptedException {
        return provision(script);
    }

    Out live(Path script) throws IOException, InterruptedException {
        return provision(script, "--live", tip());
    }

    private static Out run(List<String> command, Map<String, String> env) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("provision-out", ".txt");

        builder.environment().putAll(env);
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
}

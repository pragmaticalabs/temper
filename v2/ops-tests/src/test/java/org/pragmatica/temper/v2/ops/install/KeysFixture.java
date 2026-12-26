package org.pragmatica.temper.v2.ops.install;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.pragmatica.temper.v2.ops.HermeticProcess;

/// A fake host for `ops/v2/install/temper-keys` (INSTALL K1+K2): `ops/` is a copy of the scripts with `lib/root-io` replaced by a LOGGING WRAPPER
/// (it appends the argv of every call, never stdin, to `rio.log`, then runs the real root-io copied beside it), `root/` is the host's `/`,
/// `tools/` holds a fake `stat` (group names), `bin/` a fake `ssh-keygen`. The test cannot be uid 0, so root-io runs with its own seam
/// (`--seam-anchor`, `--seam-uid`, `--seam-gid`), as in the provisioner's and root-io's tests.
/// A script that does not exist yet is not an error of the fixture: [#run] answers rc 127, so the red run fails on an assertion.
final class KeysFixture {
    static final Path SRC = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    static final List<String> CONTROLLER_FILES = List.of("temperd.env", "temper2-pg.pw", "tunnel.env", "tunnel-key", "agent.env");

    record Out(int rc, String out, String err) {
        String text() {
            return out + err;
        }
    }

    final Path work;
    final Path ops;
    final Path root;
    final Path tools;
    final Path bin;
    final Path script;
    final int uid;
    final int gid;

    KeysFixture(Path tmp) throws IOException {
        this.work = tmp.toRealPath();
        this.uid = (Integer) Files.getAttribute(work, "unix:uid");
        this.gid = (Integer) Files.getAttribute(work, "unix:gid");
        dir(work);
        this.ops = dir(work.resolve("ops"));
        var install = dir(ops.resolve("install"));
        var lib = dir(ops.resolve("lib"));
        this.root = dir(work.resolve("root"));
        dir(root.resolve("etc"));
        this.tools = dir(work.resolve("tools"));
        this.bin = dir(work.resolve("bin"));
        this.script = install.resolve("temper-keys");
        copy(SRC.resolve("install/temper-keys"), script);
        copy(SRC.resolve("install/temper-keys-gen"), install.resolve("temper-keys-gen"));
        copy(SRC.resolve("install/temper2-pg.names"), install.resolve("temper2-pg.names"));
        copy(SRC.resolve("lib/root-io"), lib.resolve("root-io.real"));
        write(lib.resolve("root-io"), """
                #!/bin/sh
                W=$(cd "$(dirname "$0")/../.." && pwd)
                echo "$*" >> "$W/rio.log"
                "$(dirname "$0")/root-io.real" "$@"
                rc=$?
                # the kill hook: once `kill.after` (a count) key-file writes are in the log, the caller (the script under test) dies as by SIGKILL
                if [ -f "$W/kill.after" ]; then
                  n=$(grep -cE ' write .*/etc/temper/(temperd[.]env|temper2-pg[.]pw|tunnel[.]env|tunnel-key|agent[.]env)$' "$W/rio.log")
                  [ "$n" -ge "$(cat "$W/kill.after")" ] && kill -KILL $PPID
                fi
                exit $rc
                """, "rwxr-xr-x");
        write(tools.resolve("stat"), """
                #!/bin/sh
                # the host's `stat -c %G PATH`: a name from groups (`<file name> <group>` lines), else the healthy host's answer
                W=$(cd "$(dirname "$0")/.." && pwd)
                [ "$1" = -c ] && [ "$2" = %G ] || { echo "stat: bad flags $*" >&2; exit 2; }
                b=${3##*/}
                g=$(grep "^$b " "$W/groups" 2>/dev/null | cut -d' ' -f2)
                if [ -z "$g" ]; then case $b in tunnel-key|agent.env) g=temper;; *) g=root;; esac; fi
                echo "$g"
                """, "rwxr-xr-x");
        write(bin.resolve("ssh-keygen"), """
                #!/bin/sh
                W=$(cd "$(dirname "$0")/.." && pwd)
                f=
                while [ $# -gt 0 ]; do case $1 in -f) f=$2; shift 2;; *) shift;; esac; done
                [ -n "$f" ] || exit 2
                [ -e "$W/keygen.fail" ] && { echo "ssh-keygen: boom" >&2; exit 1; }
                body=$(head -c 96 /dev/urandom | base64 | tr -d '\\n=' | fold -w 70)
                printf -- '-----BEGIN OPENSSH PRIVATE KEY-----\\n%s\\n-----END OPENSSH PRIVATE KEY-----\\n' "$body" > "$f"
                chmod 600 "$f"
                printf 'ssh-ed25519 AAAAC3NzaC1lZDI1NTE5%s temper-tunnel\\n' "$(head -c 24 /dev/urandom | base64 | tr -d '\\n=+/')" > "$f.pub"
                """, "rwxr-xr-x");
    }

    private static Path dir(Path path) throws IOException {
        Files.createDirectories(path);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwxr-xr-x"));
        return path;
    }

    private static void copy(Path from, Path to) throws IOException {
        if (Files.isRegularFile(from)) {
            Files.copy(from, to);
            Files.setPosixFilePermissions(to, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    private static void write(Path path, String text, String mode) throws IOException {
        Files.writeString(path, text);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    /// The host's `stat` answers `group` for the file named `name` from now on.
    void groupOf(String name, String group) throws IOException {
        var file = work.resolve("groups");

        Files.writeString(file, (Files.exists(file) ? Files.readString(file) : "") + name + " " + group + "\n");
    }

    /// The one source of the database's user, name and port, as the fixture's install dir holds it from now on.
    void pgNames(String text) throws IOException {
        Files.writeString(ops.resolve("install/temper2-pg.names"), text);
    }

    void keygenFails() throws IOException {
        Files.writeString(work.resolve("keygen.fail"), "x");
    }

    /// The next `place --live` dies as by SIGKILL right after its `n`-th key-file write has landed (the journal write is not a key file).
    void killAfterKeyWrites(int n) throws IOException {
        long done = rioLog().lines().filter(l -> l.matches(".* write .*/etc/temper/(temperd[.]env|temper2-pg[.]pw|tunnel[.]env|tunnel-key|agent[.]env)")).count();

        Files.writeString(work.resolve("kill.after"), Long.toString(done + n));
    }

    void noKill() throws IOException {
        Files.deleteIfExists(work.resolve("kill.after"));
    }

    String rioLog() throws IOException {
        var log = work.resolve("rio.log");

        return Files.exists(log) ? Files.readString(log) : "";
    }

    Path etc(String name) {
        return root.resolve("etc/temper").resolve(name);
    }

    List<String> rootOptions() {
        return List.of("--root", root.toString(), "--tools", tools.toString(), "--seam-anchor", work.toString(), "--seam-uid", Integer.toString(uid), "--seam-gid",
                       Integer.toString(gid));
    }

    /// The controller host every generated set is made for (its own agent key goes into bigboy.tar).
    static final String CONTROLLER_HOST = "bigboy";
    /// The cloud host a test mints when it needs an agent-only tar.
    static final String CLOUD_HOST = "cloudbb-14";

    /// `temper-keys gen DIR --host bigboy` with the fake ssh-keygen.
    Out gen(Path dir) throws IOException, InterruptedException {
        return run(null, "gen", dir.toString(), "--host", CONTROLLER_HOST, "--ssh-keygen", bin.resolve("ssh-keygen").toString());
    }

    /// `temper-keys host DIR NAME`: one more host's agent key into the set in DIR.
    Out host(Path dir, String name) throws IOException, InterruptedException {
        return run(null, "host", dir.toString(), name);
    }

    /// `temper-keys drop DIR NAME`: one host's agent key out of the set in DIR.
    Out drop(Path dir, String name) throws IOException, InterruptedException {
        return run(null, "drop", dir.toString(), name);
    }

    /// The agent-only tar of [#CLOUD_HOST] (minted into DIR on the first call): what a cloud host is placed.
    byte[] agentTar(Path dir) throws IOException, InterruptedException {
        var tar = dir.resolve("agent-" + CLOUD_HOST + ".tar");

        if (!Files.exists(tar)) {
            var out = host(dir, CLOUD_HOST);

            if (out.rc() != 0) {
                throw new AssertionError("host failed: rc " + out.rc() + " " + out.text());
            }
        }
        return Files.readAllBytes(tar);
    }

    /// The key of host `name`'s entry in DIR/temperd.env (`-` written `_`, upper case).
    static String hostKey(Path dir, String name) throws IOException {
        var prefix = "TERRA_API_KEYS__" + name.toUpperCase(java.util.Locale.ROOT).replace('-', '_') + "__KEY=";

        return Files.readAllLines(dir.resolve("temperd.env")).stream().filter(l -> l.startsWith(prefix)).map(l -> l.substring(prefix.length()))
                    .findFirst().orElseThrow(() -> new AssertionError("no entry " + prefix + " in temperd.env"));
    }

    /// The host this fake machine is, by its provisioner-installed /etc/temper/terms (`host = "NAME"`); null: the host each place names (a healthy host).
    String machine;

    /// `place`: with no `--host` in `extra`, the tar's own host is named (agent.host of an agent tar, else the controller host). Before the run the fake
    /// /etc/temper/terms names [#machine], or that same host when [#machine] is null: what the provisioner left on the right machine.
    Out place(byte[] tar, String... extra) throws IOException, InterruptedException {
        var args = new ArrayList<String>(List.of("place"));
        var named = List.of(extra).contains("--host");
        var host = named ? extra[List.of(extra).indexOf("--host") + 1] : hostOfTar(tar);

        args.addAll(rootOptions());
        args.addAll(List.of(extra));
        if (!named) {
            args.addAll(List.of("--host", host));
        }
        terms(machine == null ? host : machine);
        return run(tar, args.toArray(String[]::new));
    }

    /// The provisioner's terms file of the fake machine, naming `host` (only its `host` line is read by place).
    void terms(String host) throws IOException {
        var dir = root.resolve("etc/temper");

        if (!Files.isDirectory(dir)) {
            dir(dir);
        }
        write(dir.resolve("terms"), "schema = 1\nhost = \"" + host + "\"\ncontroller = false\n", "rw-r--r--");
    }

    /// agent.host of an agent tar (its one non-secret line), else the controller host.
    static String hostOfTar(byte[] tar) {
        for (var at = 0; at + 512 <= tar.length; ) {
            var name = new String(tar, at, 100, StandardCharsets.UTF_8).replace("\0", "");
            var size = sizeOf(tar, at);

            if (name.isEmpty()) {
                break;
            }
            if (name.equals("agent.host") && at + 512 + size <= tar.length) {
                return new String(tar, at + 512, size, StandardCharsets.UTF_8).strip();
            }
            at += 512 + (size + 511) / 512 * 512;
        }
        return CONTROLLER_HOST;
    }

    /// Member `member` of a ustar tar as text; an AssertionError when the tar has no such member.
    static String tarText(byte[] tar, String member) {
        for (var at = 0; at + 512 <= tar.length; ) {
            var name = new String(tar, at, 100, StandardCharsets.UTF_8).replace("\0", "");
            var size = sizeOf(tar, at);

            if (name.isEmpty()) {
                break;
            }
            if (name.equals(member) && at + 512 + size <= tar.length) {
                return new String(tar, at + 512, size, StandardCharsets.UTF_8);
            }
            at += 512 + (size + 511) / 512 * 512;
        }
        throw new AssertionError("no member " + member + " in the tar");
    }

    private static int sizeOf(byte[] tar, int at) {
        var text = new String(tar, at + 124, 12, StandardCharsets.UTF_8).replace("\0", "").trim();

        try {
            return text.isEmpty() ? 0 : Integer.parseInt(text, 8);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /// The key files and the stamp: none of them exists under the fake /etc/temper (the terms file is the provisioner's, not place's).
    boolean noKeyFiles() {
        return java.util.stream.Stream.concat(CONTROLLER_FILES.stream(), java.util.stream.Stream.of("keys.gen")).noneMatch(n -> Files.exists(etc(n)));
    }

    Out check(String set, String... extra) throws IOException, InterruptedException {
        var args = new ArrayList<String>(List.of("check", set));

        args.addAll(rootOptions());
        args.addAll(List.of(extra));
        return run(null, args.toArray(String[]::new));
    }

    Out run(byte[] stdin, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(script.toString()));

        command.addAll(List.of(args));

        Process process;

        try {
            process = HermeticProcess.start(HermeticProcess.builder(command, Map.of("PATH", "/usr/bin:/bin", "LC_ALL", "C", "HOME", work.toString())).directory(work.toFile()));
        } catch (IOException e) {
            return new Out(127, "", "cannot start " + script + ": " + e.getMessage());
        }

        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var pumpOut = new Thread(() -> pump(process.getInputStream(), out));
        var pumpErr = new Thread(() -> pump(process.getErrorStream(), err));

        pumpOut.start();
        pumpErr.start();
        try (var stream = process.getOutputStream()) {
            if (stdin != null) {
                stream.write(stdin);
            }
        } catch (IOException ignored) {
            // the script refused before it read its input
        }
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return new Out(-1, out.toString(StandardCharsets.UTF_8), "NO ANSWER");
        }
        pumpOut.join();
        pumpErr.join();
        return new Out(process.exitValue(), out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private static void pump(java.io.InputStream in, ByteArrayOutputStream sink) {
        try {
            in.transferTo(sink);
        } catch (IOException ignored) {
            // the child went away
        }
    }

    // ---- what gen produced ---------------------------------------------------------------------------------------------------

    /// A generated key dir: `gen` into `tmp/keys`, which must succeed (the caller asserts nothing on it).
    Path generated() throws IOException, InterruptedException {
        var dir = work.resolve("keys");
        var out = gen(dir);

        if (out.rc() != 0) {
            throw new AssertionError("gen failed: rc " + out.rc() + " " + out.text());
        }
        return dir;
    }

    /// Every secret value of a generated dir (never printed by a script): every API key (the `__ROLES` values are not secret), the DB password and the private key's body lines.
    static List<String> secrets(Path dir) throws IOException {
        var found = new ArrayList<String>();

        for (var line : Files.readAllLines(dir.resolve("temperd.env"))) {
            var at = line.indexOf('=');

            if (line.startsWith("TERRA_API_KEYS__") && line.substring(0, at).endsWith("__KEY")) {
                found.add(line.substring(at + 1));
            }
        }
        found.add(Files.readString(dir.resolve("temper2-pg.pw")).strip());
        for (var line : Files.readAllLines(dir.resolve("tunnel-key"))) {
            if (!line.startsWith("-----")) {
                found.add(line);
            }
        }
        return found;
    }

    static Map<String, byte[]> members(Path dir, List<String> names) throws IOException {
        var map = new LinkedHashMap<String, byte[]>();

        for (var name : names) {
            map.put(name, Files.readAllBytes(dir.resolve(name)));
        }
        return map;
    }

    /// A ustar archive of the entries, `type` being the tar type flag ('0' file, '5' directory, '2' symlink).
    record Entry(String name, char type, byte[] data, String link) {
        static Entry file(String name, byte[] data) {
            return new Entry(name, '0', data, "");
        }

        static Entry file(String name, String data) {
            return file(name, data.getBytes(StandardCharsets.UTF_8));
        }
    }

    static byte[] tar(List<Entry> entries) {
        var out = new ByteArrayOutputStream();

        for (var e : entries) {
            var header = new byte[512];

            put(header, 0, 100, e.name());
            put(header, 100, 8, "0000600");
            put(header, 108, 8, "0000000");
            put(header, 116, 8, "0000000");
            put(header, 124, 12, String.format("%011o", e.type() == '0' ? e.data().length : 0));
            put(header, 136, 12, "00000000000");
            for (int i = 148; i < 156; i++) {
                header[i] = ' ';
            }
            header[156] = (byte) e.type();
            put(header, 157, 100, e.link());
            put(header, 257, 6, "ustar");
            header[263] = '0';
            header[264] = '0';
            long sum = 0;

            for (var b : header) {
                sum += b & 0xff;
            }
            put(header, 148, 7, String.format("%06o", sum));
            header[154] = 0;
            header[155] = ' ';
            out.writeBytes(header);
            if (e.type() == '0') {
                out.writeBytes(e.data());
                out.writeBytes(new byte[(512 - e.data().length % 512) % 512]);
            }
        }
        out.writeBytes(new byte[1024]);
        return out.toByteArray();
    }

    private static void put(byte[] block, int at, int width, String text) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);

        System.arraycopy(bytes, 0, block, at, Math.min(bytes.length, width));
    }

    static byte[] tarOf(Map<String, byte[]> members) {
        var entries = new ArrayList<Entry>();

        members.forEach((name, data) -> entries.add(Entry.file(name, data)));
        return tar(entries);
    }

    static byte[] bigboyTar(Path dir) throws IOException {
        return Files.readAllBytes(dir.resolve("bigboy.tar"));
    }
}

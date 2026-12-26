package org.pragmatica.temper.v2.ops.install;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.pragmatica.temper.v2.ops.HermeticProcess;


/// A fake root for the `temper-install` controller and terms subcommands (INSTALL C2, C3). `root/` is the host's `/`; the layout `work/ops/v2/{lib,install}`
/// mirrors the host's, so the script finds root-io where it expects it, and `work` is the seam anchor. `src/` is a one-commit git checkout holding temper-terms.
/// `temper-install` runs from the same layout (its shebang is python3 -IS); `tools/` is an empty fake tool directory, which a fake root requires.
final class InstallFixture {
    /// Real `systemctl show` output of the live temperd unit on bigboy (systemd 255); provenance in its header.
    static final Path SHOW_CAPTURE = Path.of("src", "test", "resources", "systemd-captures", "systemctl-show-temperd-active.txt").toAbsolutePath();
    static final Path ROOT_IO = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "install", "temper-install").toAbsolutePath().normalize();
    static final String TIP = "0123456789abcdef0123456789abcdef01234567";
    static final String OLD_TIP = "fedcba9876543210fedcba9876543210fedcba98";
    static final String ZIP_NAME = "temperd-terra.zip";
    static final String LIB = "usr/local/lib/temper-v2";
    static final String TERMS_SUBDIR = "v2/temper-terms/src/main/python";
    static final String TERMS_BODY = "#!/usr/bin/python3 -IS\n# temper-terms, fixture\n";
    static final String CANARY = "CANARY-8f3a91c7-key-value";
    static final String IMAGE = "postgres:16@sha256:ce81150802644ddfac1db4da9e63be6f2a3818aa6ee98a7a28838aeea65dc37a";  // root-io's PINS pg_image (C-STK-R1 1)
    static final String JAVA_HOME = "/usr/lib/jvm/jdk-25";
    static final String PG_IP = "172.17.0.2";
    static final Path NAMES = Path.of("..", "..", "ops", "v2", "install", "temper2-pg.names").toAbsolutePath().normalize();
    static final String NAMES_FILE = "usr/local/lib/temper-v2/install/temper2-pg.names";
    static final String GEN_FILE = "etc/temper/keys.gen";
    static final String PG_GEN_FILE = "etc/temper/temper2-pg.gen";
    static final String GEN1 = "0123456789abcdef";
    static final String GEN2 = "fedcba9876543210";
    static final String ENV_FILE = "etc/temper/temperd.env";
    static final String PW_FILE = "etc/temper/temper2-pg.pw";
    static final String UNIT = "etc/systemd/system/temperd.service";
    static final String LIMITS = "etc/systemd/system/temperd.service.d/10-limits.conf";
    static final String IPFILTER = "etc/systemd/system/temperd.service.d/20-ipfilter.conf";
    static final List<String> MUTATING = List.of("useradd", "docker volume create", "docker run", "docker start", "daemon-reload", "enable", "restart");

    record Out(int rc, String out) {}

    /// A release as the build makes it: the zip, its sha256, and the parts a test may want to change.
    record Release(byte[] zip, String sha) {}

    final Path work;
    final Path root;
    final Path src;
    final String uid;
    final Path tools;
    final Path state;
    final Path trace;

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
        Files.copy(SHOW_CAPTURE, work.resolve("show.capture"));
        Files.copy(SCRIPT, work.resolve("ops/v2/install/temper-install"));
        this.tools = dir(work.resolve("tools"));
        this.state = work.resolve("state");
        this.trace = work.resolve("trace.log");
        Files.setPosixFilePermissions(work.resolve("ops/v2/lib/root-io"), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(work.resolve("ops/v2/install/temper-install"), PosixFilePermissions.fromString("rwxr-xr-x"));
        dir(root);

        for (var p : List.of("srv", "srv/temper", "usr", "usr/local", "usr/local/lib", LIB)) {
            dir(root.resolve(p));
        }
        writeSource();
        Files.createDirectories(root.resolve("etc/temper"));
        Files.createDirectories(root.resolve("etc/systemd/system"));
        Files.createDirectories(state);
        Files.writeString(trace, "");
        Files.writeString(root.resolve("etc/passwd"), "root:x:0:0:root:/root:/bin/bash\ntemper:x:1001:1001:temper:/home/temper:/bin/bash\n");
        Files.writeString(root.resolve("etc/shadow"), "root:*:19000:0:99999:7:::\ntemper:!:19000:0:99999:7:::\n");
        Files.writeString(root.resolve(GEN_FILE), "complete controller " + GEN1 + "\n");
        secret(ENV_FILE, "TERRA_API_KEYS__ADMIN__KEY=" + CANARY + "\n", "rw-------");
        secret(PW_FILE, CANARY + "-pw\n", "rw-------");
        writeTools();
        tighten();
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

    /// A host on which the controller is already installed, BY `temper-install controller --live` from a release zip as the build makes it (no unix modes in
    /// the zip): `/srv/temper/controller` is the link to `controller-<TIP>`, whose files root-io wrote (`bin/terra` 0444, directories 0555). `temper-install temperd`
    /// also needs the installed `temper2-pg.names` under LIB. The controller and terms tests start from a host WITHOUT `srv/temper/controller`: their link step refuses a directory there.
    static InstallFixture forTemperd(Path work) throws Exception {
        var fx = new InstallFixture(work);

        Files.createDirectories(fx.root.resolve(NAMES_FILE).getParent());
        Files.copy(NAMES, fx.root.resolve(NAMES_FILE));
        fx.tighten();

        var release = release(files());
        var out = fx.controller(fx.publish(release.zip(), release.sha()), release.sha(), "--live");

        if (out.rc() != 0) {
            throw new AssertionError("the fixture's controller install: " + out.out());
        }

        return fx;
    }

    /// `bin/terra` of the controller tree `temper-install controller` installed.
    Path terra() {
        return root.resolve("srv/temper/controller-" + TIP + "/bin/terra");
    }

    /// `temper-install temperd` exactly as the host would run it: no `tighten`, so a mode a test set stays the mode the script meets.
    Out temperdAsIs(boolean live) throws Exception {
        return temperdAsIs(live, TIP);
    }

    Out temperdAsIs(boolean live, String tip) throws Exception {
        var args = new ArrayList<String>(List.of("temperd", "--tip", tip, "--java-home", JAVA_HOME));

        if (live) {
            args.add("--live");
        }

        return run(args);
    }

    private void secret(String rel, String content, String perms) throws IOException {
        var p = root.resolve(rel);

        Files.writeString(p, content);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(perms));
    }

    void setMode(String rel, String perms) throws IOException {
        Files.setPosixFilePermissions(root.resolve(rel), PosixFilePermissions.fromString(perms));
    }

    void remove(String rel) throws IOException {
        Files.delete(root.resolve(rel));
    }

    /// Replaces one property of the replayed capture (`systemctl show` prints `Prop=<value>`; an empty value is an empty property).
    void showOverride(String prop, String value) throws IOException {
        Files.writeString(work.resolve("show." + prop), value);
    }

    void flag(String name) throws IOException {
        Files.writeString(work.resolve(name), "1");
    }

    void addVolume(String name, String label) throws IOException {
        Files.writeString(state.resolve("vol." + name), label);
    }

    void addContainer(String name, String image, String mount, String label, boolean running) throws IOException {
        Files.writeString(state.resolve("ct." + name + ".image"), image);
        Files.writeString(state.resolve("ct." + name + ".mount"), mount);
        Files.writeString(state.resolve("ct." + name + ".label"), label);
        Files.writeString(state.resolve("ct." + name + ".running"), String.valueOf(running));
        Files.writeString(state.resolve("ct." + name + ".ip"), running ? PG_IP : "");
    }

    void listen(int port) throws IOException {
        Files.writeString(state.resolve("listening"), "LISTEN 0 4096 127.0.0.1:" + port + " 0.0.0.0:*\n", java.nio.file.StandardOpenOption.CREATE,
                          java.nio.file.StandardOpenOption.APPEND);
    }

    void plant(String rel, String content) throws IOException {
        Files.writeString(root.resolve(rel), content);
        tighten();
    }

    String file(String rel) throws IOException {
        return Files.readString(root.resolve(rel));
    }

    String traceText() throws IOException {
        return Files.readString(trace);
    }

    private void tool(String name, String body) throws IOException {
        var p = tools.resolve(name);

        Files.writeString(p, "#!/bin/bash\nWORK=\"$(cd \"$(dirname \"$0\")/..\" && pwd)\"; ROOT=\"$WORK/root\"; S=\"$WORK/state\"; TRACE=\"$WORK/trace.log\"\n" + body);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void writeTools() throws IOException {
        tool("getent", """
                f="$ROOT/etc/$1"; grep "^$2:" "$f" || exit 2
                """);
        tool("useradd", """
                echo "useradd $*" >> "$TRACE"
                for last; do :; done
                echo "$last:x:998:998:installed:/nonexistent:/usr/sbin/nologin" >> "$ROOT/etc/passwd"
                echo "$last:!:19000:0:99999:7:::" >> "$ROOT/etc/shadow"
                """);
        tool("test", """
                [ -x "$ROOT$2" ]
                """);
        tool("readlink", """
                readlink "$ROOT$1"
                """);
        tool("ss", """
                echo "ss $*" >> "$TRACE"; echo "State Recv-Q Send-Q Local Peer"; [ -e "$S/listening" ] && cat "$S/listening"; exit 0
                """);
        tool("curl", """
                echo "curl $*" >> "$TRACE"; [ -e "$WORK/curl.down" ] && exit 22; echo UP; exit 0
                """);
        tool("journalctl", """
                echo "journalctl $*" >> "$TRACE"; if [ -e "$WORK/journal" ]; then cat "$WORK/journal"; else echo "temperd started"; fi
                """);
        tool("temper-keys", """
                echo "temper-keys $*" >> "$TRACE"
                [ -e "$WORK/keys.fail" ] && { echo "mixed generation" >&2; exit 1; }
                exit 0
                """);
        tool("temper-terms", """
                echo "temper-terms $0 $*" >> "$TRACE"
                [ -e "$WORK/terms.fail" ] && { echo "refused: terms-absent" >&2; exit 83; }
                case "$*" in
                  "derive temperd memory_max") echo 8589934592;;
                  "derive temperd memory_min") echo 4294967296;;
                  "derive temperd xmx") echo 6442450944;;
                  "get P") echo 2147483648;;
                  *) echo "usage" >&2; exit 83;;
                esac
                """);
        tool("systemctl", """
                echo "systemctl $*" >> "$TRACE"
                U="$ROOT/etc/systemd/system/temperd.service"
                [ "$1" = "--quiet" ] && shift
                case "$1" in
                  daemon-reload) exit 0;;
                  is-active) [ -e "$S/active" ] && { echo active; exit 0; }; echo inactive; exit 3;;
                  enable) touch "$S/enabled" "$S/active"; exit 0;;
                  restart) touch "$S/active"; exit 0;;
                  show)
                    shift
                    while [ $# -gt 0 ]; do
                      case "$1" in
                        -p) shift
                          for prop in ${1//,/ }; do case "$prop" in
                            # User, ActiveState, UnitFileState, MemoryMax: hand-written rows (they follow the unit file / state the test built; the capture is of the live unit).
                            User) echo "User=$(grep -h '^User=' "$U" | cut -d= -f2)";;
                            ActiveState) [ -e "$S/active" ] && echo ActiveState=active || echo ActiveState=inactive;;
                            UnitFileState) if [ -e "$S/enabled" ]; then echo UnitFileState=enabled; elif [ -e "$U" ]; then echo UnitFileState=disabled; else echo UnitFileState=; fi;;
                            IPAddressDeny|IPAddressAllow) if [ -e "$WORK/show.$prop" ]; then echo "$prop=$(cat "$WORK/show.$prop")"; else grep "^$prop=" "$WORK/show.capture"; fi;;
                            MemoryMax) echo "MemoryMax=$(grep -h '^MemoryMax=' "$U.d"/*.conf 2>/dev/null | cut -d= -f2)";;
                          esac; done;;
                      esac
                      shift
                    done; exit 0;;
                esac
                exit 0
                """);
        tool("docker", """
                echo "docker $*" >> "$TRACE"
                case "$1 $2" in
                  "volume ls") for f in "$S"/vol.*; do [ -e "$f" ] && echo "${f##*/vol.}"; done; exit 0;;
                  "volume inspect") [ -e "$S/vol.$5" ] || exit 1; cat "$S/vol.$5"; echo; exit 0;;
                  "volume create") printf '%s' "${4#*=}" > "$S/vol.$5"; echo "$5"; exit 0;;
                  "ps -a") for f in "$S"/ct.*.image; do [ -e "$f" ] && { n="${f##*/ct.}"; echo "${n%.image}"; }; done; exit 0;;
                  "exec "*) exit 0;;
                esac
                case "$1" in
                  inspect) n=$4; case "$3" in
                    *Running*) cat "$S/ct.$n.running";; *IPAddress*) cat "$S/ct.$n.ip";; *Mounts*) cat "$S/ct.$n.mount";;
                    *Config.Image*) cat "$S/ct.$n.image";; *Labels*) cat "$S/ct.$n.label";; esac; echo; exit 0;;
                  start) echo true > "$S/ct.$2.running"; echo "$(cat "$WORK/pg.ip" 2>/dev/null || echo 172.17.0.2)" > "$S/ct.$2.ip"; echo "$2"; exit 0;;
                  run) name=; mount=; label=; for a in "$@"; do last=$a; done
                    prev=; for a in "$@"; do
                      case "$prev" in --name) name=$a;; --label) label=${a#*=};; -v) case "$a" in *:/var/lib/postgresql/data) mount=${a%%:*};; esac;; esac
                      prev=$a; done
                    echo "$last" > "$S/ct.$name.image"; echo "$mount" > "$S/ct.$name.mount"; echo "$label" > "$S/ct.$name.label"
                    echo true > "$S/ct.$name.running"; echo "$(cat "$WORK/pg.ip" 2>/dev/null || echo 172.17.0.2)" > "$S/ct.$name.ip"; echo "$name"; exit 0;;
                esac
                exit 1
                """);
    }

    /// Every directory 0755 and no file group- or other-writable: root-io's walk refuses anything else (the JVM's umask is not ours to know).
    void tighten() throws IOException {
        try (Stream<Path> s = Files.walk(work)) {
            for (var p : (Iterable<Path>) s::iterator) {
                if (Files.isSymbolicLink(p) || p.toString().contains("/srv/temper/controller-")) {  // an installed tree keeps the modes root-io gave it
                    continue;
                }

                var perms = Files.getPosixFilePermissions(p);

                perms.remove(PosixFilePermission.GROUP_WRITE);
                perms.remove(PosixFilePermission.OTHERS_WRITE);

                if (Files.isDirectory(p)) {
                    perms.addAll(PosixFilePermissions.fromString("rwxr-xr-x"));
                }

                Files.setPosixFilePermissions(p, perms);
            }
        }
    }

    /// The script under test, placed beside a `lib/root-io` as the installed tree has them (`<work>/ops/v2/install/temper-install`).
    Path install(Path script) throws IOException {
        var dir = work.resolve("ops/v2/install");

        Files.createDirectories(dir);
        Files.createDirectories(work.resolve("ops/v2/lib"));

        var installed = dir.resolve("temper-install");

        Files.copy(script, installed, StandardCopyOption.REPLACE_EXISTING);
        Files.copy(ROOT_IO, work.resolve("ops/v2/lib/root-io"), StandardCopyOption.REPLACE_EXISTING);
        Files.setPosixFilePermissions(installed, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(work.resolve("ops/v2/lib/root-io"), PosixFilePermissions.fromString("rwxr-xr-x"));
        tighten();

        return installed;
    }

    Out temperd(boolean live, String... extra) throws Exception {
        return temperd(SCRIPT, live, extra);
    }

    Out temperd(Path script, boolean live, String... extra) throws Exception {
        var command = new ArrayList<String>(List.of(install(script).toString(), "temperd", "--tip", TIP, "--java-home", JAVA_HOME));

        command.addAll(List.of(extra));

        if (live) {
            command.add("--live");
        }

        command.addAll(List.of("--root", root.toString(), "--tools", tools.toString(), "--seam-anchor", work.toString(), "--seam-uid", uid));

        return exec(command);
    }

    void stopContainer(String name) throws IOException {
        Files.writeString(state.resolve("ct." + name + ".running"), "false");
        Files.writeString(state.resolve("ct." + name + ".ip"), "");
    }

    Out pgRecord(boolean live) throws Exception {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString(), "pg-record"));

        if (live) {
            command.add("--live");
        }

        command.addAll(List.of("--root", root.toString(), "--tools", tools.toString(), "--seam-anchor", work.toString(), "--seam-uid", uid));

        return exec(command);
    }

    Out raw(String... args) throws Exception {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString()));

        command.addAll(List.of(args));

        return exec(command);
    }


    static String uid() throws Exception {
        return exec(List.of("id", "-u")).out().trim();
    }

    /// path -> mode and sha-256 of every file under root/ and state/ (the trace is outside both), to show a run changed nothing.
    Map<String, String> hostSnapshot() throws Exception {
        tighten();
        return hostSnapshotAsIs();
    }

    /// `hostSnapshot` without `tighten`: a mode a test set (a group-writable directory) is still the mode at the snapshot and at the run.
    Map<String, String> hostSnapshotAsIs() throws Exception {
        var result = new TreeMap<String, String>();

        for (var top : List.of(root, state)) {
            try (Stream<Path> s = Files.walk(top)) {
                for (var p : (Iterable<Path>) s::iterator) {
                    if (Files.isRegularFile(p)) {
                        result.put(work.relativize(p).toString(), PosixFilePermissions.toString(Files.getPosixFilePermissions(p)) + " " + sha(Files.readAllBytes(p)));
                    }
                }
            }
        }

        return result;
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

    /// LIB/terms as temper-provision's LIB move leaves it (#310: the provisioner is the only writer of LIB; `temper-install terms` only checks): root-io's own
    /// install-from-commit of the commit's temper-terms tree, run directly with this fixture's seam.
    void placeTermsAsTheProvisioner(String commit) throws Exception {
        var out = exec(List.of(work.resolve("ops/v2/lib/root-io").toString(), "--root", root.toString(), "--seam-anchor", work.toString(), "--seam-uid", uid,
                               "install-from-commit", "--src", src.toString(), "--commit", commit, "--subdir", TERMS_SUBDIR, "--dest", "/" + LIB + "/terms"));

        if (out.rc() != 0) {
            throw new IllegalStateException("placing LIB/terms failed: " + out.out());
        }
    }

    Out run(List<String> args) throws Exception {
        var command = new ArrayList<String>(List.of(work.resolve("ops/v2/install/temper-install").toString()));

        command.addAll(args);
        command.addAll(List.of("--root", root.toString(), "--tools", work.resolve("tools").toString(), "--seam-anchor", work.toString(), "--seam-uid", uid));
        return exec(command);
    }

    static Out exec(List<String> command) throws Exception {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("install-out", ".txt");

        builder.environment().put("PATH", "/usr/bin:/bin:/usr/local/bin");
        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());

        var process = HermeticProcess.start(builder);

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
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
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

        var process = HermeticProcess.start(builder);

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

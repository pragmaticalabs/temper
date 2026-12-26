package org.pragmatica.temper.v2.ops.install;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.ops.HermeticProcess;


/// A fake bigboy for `temper-install tunnel`: `root/` is `/`, `tools/` holds a fake systemctl that logs its argv to `trace.log` OUTSIDE the root,
/// so a refusal can be shown to leave the host byte-identical. `tunnel.env` and `tunnel-key` are seeded with CANARY (lane-keys' files: this lane only
/// reads their existence, mode and owner).
final class TunnelFixture {
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "install", "temper-install").toAbsolutePath().normalize();
    static final Path ROOT_IO = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();
    static final String CANARY = "CANARY-5d21c0aa-tunnel-key-value";
    static final String HOSTKEY = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIHostKeyOfCloudbb9HostKeyOfCloudbb9HostKey";
    static final String HOSTKEY2 = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOtherHostKeyOtherHostKeyOtherHostKeyOtherHos";
    static final String UNIT = "etc/systemd/system/temper-tunnel@.service";
    static final String CONF = "etc/temper/tunnel-ssh.conf";
    static final String KNOWN = "etc/temper/known_hosts";
    static final String ENV = "etc/temper/tunnel.env";
    static final String KEYFILE = "etc/temper/tunnel-key";

    record Out(int rc, String out) {}

    final Path work;
    final Path root;
    final Path tools;
    final Path trace;

    TunnelFixture(Path work) throws IOException {
        this.work = work;
        this.root = work.resolve("root");
        this.tools = work.resolve("tools");
        this.trace = work.resolve("trace.log");
        Files.createDirectories(root.resolve("etc/temper"));
        Files.createDirectories(root.resolve("etc/systemd/system"));
        Files.createDirectories(tools);
        Files.writeString(trace, "");
        write(ENV, "TEMPER_TUNNEL_KEY=" + CANARY + "\n", "rw-------");
        write(KEYFILE, "-----BEGIN OPENSSH PRIVATE KEY-----\n" + CANARY + "\n", "rw-r-----");

        var systemctl = tools.resolve("systemctl");

        Files.writeString(systemctl, """
                #!/bin/bash
                WORK="$(cd "$(dirname "$0")/.." && pwd)"
                echo "systemctl $*" >> "$WORK/trace.log"
                case "$1" in
                  show) if [ -e "$WORK/needreload" ]; then echo NeedDaemonReload=yes; else echo NeedDaemonReload=no; fi;;
                esac
                exit 0
                """);
        Files.setPosixFilePermissions(systemctl, PosixFilePermissions.fromString("rwxr-xr-x"));

        // the real temper-keys comes with #268; this one logs its argv and exits non-zero while `keys.fail` exists
        var keys = tools.resolve("temper-keys");

        Files.writeString(keys, """
                #!/bin/bash
                WORK="$(cd "$(dirname "$0")/.." && pwd)"
                echo "temper-keys $*" >> "$WORK/trace.log"
                [ -e "$WORK/keys.fail" ] && { echo "temper-keys: controller key set is incomplete" >&2; exit 1; }
                [ -e "$WORK/keys.stderronly" ] && { echo "temper-keys: warning only" >&2; exit 0; }
                echo "controller key set ok"
                exit 0
                """);
        Files.setPosixFilePermissions(keys, PosixFilePermissions.fromString("rwxr-xr-x"));
        tighten();
    }

    void write(String rel, String content, String perms) throws IOException {
        var p = root.resolve(rel);

        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(perms));
        tighten();
    }

    void chmod(String rel, String perms) throws IOException {
        Files.setPosixFilePermissions(root.resolve(rel), PosixFilePermissions.fromString(perms));
    }

    void flag(String name) throws IOException {
        Files.writeString(work.resolve(name), "1");
    }

    void remove(String rel) throws IOException {
        Files.delete(root.resolve(rel));
    }

    String file(String rel) throws IOException {
        return Files.readString(root.resolve(rel));
    }

    String traceText() throws IOException {
        return Files.readString(trace);
    }

    /// Every directory 0755 and no file group- or other-writable: root-io's walk refuses anything else (the JVM's umask is not ours to know).
    void tighten() throws IOException {
        try (Stream<Path> s = Files.walk(work)) {
            for (var p : (Iterable<Path>) s::iterator) {
                if (Files.isSymbolicLink(p)) {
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

    /// The script under test, beside a `lib/root-io` as the installed tree has them.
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

    Out tunnel(boolean live, String host, String hostKey, String... extra) throws IOException, InterruptedException {
        return tunnel(SCRIPT, live, host, hostKey, extra);
    }

    Out tunnel(Path script, boolean live, String host, String hostKey, String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(script).toString(), "tunnel", host, hostKey));

        command.addAll(List.of(extra));

        if (live) {
            command.add("--live");
        }

        command.addAll(List.of("--root", root.toString(), "--tools", tools.toString(), "--seam-anchor", work.toString(), "--seam-uid", uid()));

        return run(command);
    }

    static String uid() throws IOException, InterruptedException {
        return run(List.of("id", "-u")).out().trim();
    }

    /// path -> mode and sha-256 of every file under root/ (the trace is outside it), to show a run changed nothing.
    Map<String, String> snapshot() throws IOException {
        var result = new TreeMap<String, String>();

        try (Stream<Path> s = Files.walk(root)) {
            for (var p : (Iterable<Path>) s::iterator) {
                if (Files.isRegularFile(p)) {
                    result.put(work.relativize(p).toString(), PosixFilePermissions.toString(Files.getPosixFilePermissions(p)) + " " + sha(Files.readAllBytes(p)));
                }
            }
        }

        return result;
    }

    private static String sha(byte[] bytes) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static Out run(List<String> command) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("tunnel-out", ".txt");

        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());

        var process = HermeticProcess.start(builder);

        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();

            throw new AssertionError("timed out: " + command);
        }

        var text = Files.readString(out, StandardCharsets.UTF_8);

        Files.delete(out);

        return new Out(process.exitValue(), text);
    }
}

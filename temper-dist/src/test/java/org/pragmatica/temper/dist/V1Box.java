package org.pragmatica.temper.dist;

import org.pragmatica.temper.testsupport.HermeticProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/// A throwaway Ubuntu container for the v1-closed tests (temper v2 S0A): the host's docker CLI drives one `--privileged --pid=host`
/// container (the reader and the close read /proc in the init pid namespace, C-L3), named `v1box-<jvm pid>-<n>`, bounded by its own
/// `sleep` and removed by [#close()]. The image is built once per host from `v1box/Dockerfile` (tag = the md5 of the file).
/// Every account the tests create takes a uid from a per-box random block (`uidBase`), so two boxes sharing the host's pid namespace
/// never see each other's processes, and a uid-scoped kill reaches only its own box.
final class V1Box implements AutoCloseable {
    private static int seq;

    final String name;
    final int uidBase;

    private V1Box(String name, int uidBase) {
        this.name = name;
        this.uidBase = uidBase;
    }

    /// Null when this machine can run the box, else why not.
    static String unmet() {
        if (!BbFixtures.linux()) {
            return "the box runs against a Linux docker daemon (a build host)";
        }

        try {
            var probe = run(60, null, "docker", "version", "--format", "{{.Server.Version}}");

            return probe.rc() == 0 ? null : "needs a reachable docker daemon: " + probe.stderr();
        } catch (Exception e) {
            return "needs a reachable docker daemon: " + e;
        }
    }

    static synchronized V1Box start() throws IOException, InterruptedException {
        var dockerfile = Files.readString(Path.of("src/test/resources/v1box/Dockerfile"));
        var tag = "v1box:" + BbFixtures.md5(dockerfile.getBytes(StandardCharsets.UTF_8)).substring(0, 12);

        if (run(60, null, "docker", "image", "inspect", tag).rc() != 0) {
            var build = run(1200, dockerfile, "docker", "build", "-q", "-t", tag, "-");

            if (build.rc() != 0) {
                throw new IllegalStateException("docker build " + tag + " rc=" + build.rc() + ": " + tail(build.stderr() + build.stdout()));
            }
        }

        var name = "v1box-" + BbFixtures.RUN + "-" + (++seq);
        var base = 40000 + new java.util.Random().nextInt(15000);
        var up = run(120, null, "docker", "run", "-d", "--rm", "--privileged", "--pid=host", "--name", name, "--label", "v1box=" + BbFixtures.RUN, tag,
                     "sleep", "3600");

        if (up.rc() != 0) {
            throw new IllegalStateException("docker run rc=" + up.rc() + ": " + tail(up.stderr()));
        }

        var box = new V1Box(name, base);

        box.sh("sed -i 's/^UID_MIN.*/UID_MIN " + (base + 100) + "/; s/^UID_MAX.*/UID_MAX " + (base + 900) + "/' /etc/login.defs");
        return box;
    }

    BbFixtures.Outcome sh(String script) throws IOException, InterruptedException {
        return run(600, null, "docker", "exec", "-i", name, "bash", "-c", script);
    }

    BbFixtures.Outcome sh(long seconds, String stdin, String script) throws IOException, InterruptedException {
        return run(seconds, stdin, "docker", "exec", "-i", name, "bash", "-c", script);
    }

    /// Processes outside the box holding a uid of its block, one `<pid> uid=<uid> <comm>` each; empty when there is none. (Stub: red first.)
    List<String> foreignHolders() {
        return List.of();
    }

    /// `docker cp` of `src` to `dest` (a file path inside the box), then `chmod mode`.
    void put(Path src, String dest, String mode) throws IOException, InterruptedException {
        var cp = run(120, null, "docker", "cp", src.toString(), name + ":" + dest);

        if (cp.rc() != 0) {
            throw new IllegalStateException("docker cp " + src + " rc=" + cp.rc() + ": " + tail(cp.stderr()));
        }

        sh("chmod " + mode + " " + dest + " && chown root:root " + dest);
    }

    @Override
    public void close() {
        try {
            run(120, null, "docker", "rm", "-f", name);
        } catch (Exception ignored) {
        // the box ends by its own sleep
        }
    }

    static String tail(String s) {
        var lines = s.strip().split("\n");

        return String.join("\n", List.of(lines).subList(Math.max(0, lines.length - 12), lines.length));
    }

    static BbFixtures.Outcome run(long seconds, String stdin, String... command) throws IOException, InterruptedException {
        var builder = HermeticProcess.builder(new ArrayList<>(List.of(command)), Map.of("PATH", System.getenv("PATH")));
        var process = builder.start();
        var err = new byte[][]{new byte[0]};
        var errReader = Thread.ofVirtual().start(() -> {
            try {
                err[0] = process.getErrorStream().readAllBytes();
            } catch (IOException ignored) {
            // process gone
            }
        });
        var out = new byte[][]{new byte[0]};
        var outReader = Thread.ofVirtual().start(() -> {
            try {
                out[0] = process.getInputStream().readAllBytes();
            } catch (IOException ignored) {
            // process gone
            }
        });

        try (var in = process.getOutputStream()) {
            if (stdin != null) {
                in.write(stdin.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
        // the command may end before reading stdin
        }

        if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("timed out after " + seconds + " s: " + String.join(" ", command));
        }

        outReader.join();
        errReader.join();
        return new BbFixtures.Outcome(process.exitValue(), new String(out[0], StandardCharsets.UTF_8), new String(err[0], StandardCharsets.UTF_8));
    }
}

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

/// A throwaway Ubuntu container for the v1-closed tests (temper v2 S0A): the host's docker CLI drives one container, named
/// `v1box-<jvm pid>-<n>`, bounded by its own `sleep` and removed by [#close()]. Its run flags are in [#FLAGS], each with its reason
/// (C-S0A-BOX, C-S0A-BOX-2); there is no `--privileged`. The image is built once per host from `v1box/Dockerfile` (tag = the md5 of the file).
/// Every account the tests create takes a uid from a per-box random block (`uidBase`). The box sees the host's processes, so the
/// block does not isolate it: a fixture act that kills reaches only processes in the box's mount namespace ([#CONFINED]), and a
/// process outside the box holding a uid of the block is a setup error ([#foreignHolders()]), never a verdict.
final class V1Box implements AutoCloseable {
    /// Every `docker run` flag of the box beyond `-d --rm --name --label`, with the reason it is there. The only place that says so.
    static final String[][] FLAGS = {
        {"--pid=host", "the reader and the close read /proc in the init pid namespace; an arm that expects `identity closed` needs it (C-L3, C-S0A-BOX)"},
        {"--cap-add SYS_ADMIN", "the arms' `unshare -m`, `mount -t tmpfs` over /proc and `mount --bind` over /etc/temper (C-S0A-BOX)"},
        {"--cap-add AUDIT_CONTROL", "named by C-S0A-BOX (vs0ab); no arm of this tree reaches it [verified: grep audit over the S0A tests], kept as ruled"},
        {"--cap-add SYS_PTRACE", "the census's `stat /proc/N/exe` of another uid fails without it (run f2 on cloudbb-9: the process read census-unreadable); C-S0A-BOX-2"},
        {"--security-opt apparmor=unconfined", "docker's default AppArmor profile denies mount even with SYS_ADMIN (run f2: `unshare: cannot change root filesystem propagation`); C-S0A-BOX-2"}
    };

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
        var command = new ArrayList<>(List.of("docker", "run", "-d", "--rm"));

        for (var flag : FLAGS) {
            command.addAll(List.of(flag[0].split(" ")));
        }

        command.addAll(List.of("--name", name, "--label", "v1box=" + BbFixtures.RUN, tag, "sleep", "3600"));

        var up = run(120, null, command.toArray(String[]::new));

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

    /// Shell functions over the box's mount namespace, told apart by the root mount line of /proc/N/mountinfo. The box's capability set
    /// is C-S0A-BOX-2's, listed with the reason of each flag in [#FLAGS]: `--pid=host`, `--cap-add SYS_ADMIN`, `--cap-add AUDIT_CONTROL`,
    /// `--cap-add SYS_PTRACE`, `--security-opt apparmor=unconfined`; no `--privileged`, no device access, the default seccomp profile stays.
    /// The confinement does not rest on that set: SYS_PTRACE would let /proc/N/ns/mnt be read, but mountinfo needs no capability, and the
    /// kill below is confined by the namespace comparison alone. A process with no mountinfo (a zombie, one that just exited) has no
    /// namespace to compare and is skipped. `uidpids <lo> <hi> in|out` prints `<pid> <uid>` of every process
    /// with a real, effective, saved or fs uid in [lo, hi] whose mount namespace is (in) or is not (out) the box's.
    static final String CONFINED = """
        own=$(awk '$5=="/"' /proc/self/mountinfo)
        uidpids() {
          for s in /proc/[0-9]*/status; do
            p=${s#/proc/}; p=${p%/status}
            u=$(awk -v lo="$1" -v hi="$2" '/^Uid:/{for(i=2;i<=5;i++) if($i+0>=lo && $i+0<=hi){print $i; exit}}' "$s" 2>/dev/null)
            [ -n "$u" ] || continue
            m=$(awk '$5=="/"' "/proc/$p/mountinfo" 2>/dev/null)
            [ -n "$m" ] || continue
            if [ "$m" = "$own" ]; then [ "$3" = in ] && echo "$p $u"; else [ "$3" = out ] && echo "$p $u"; fi
          done
        }
        """;

    /// Shell: kill every process of `uid` in the box's mount namespace and wait until none is left (fails after ~10 s); outside it, nothing.
    static String killOwn(String uid) {
        return CONFINED + "for i in $(seq 1 100); do ps=$(uidpids " + uid + " " + uid + " in | cut -d' ' -f1); [ -z \"$ps\" ] && break; kill -KILL $ps 2>/dev/null; sleep 0.1; done\n"
               + "[ -z \"$(uidpids " + uid + " " + uid + " in)\" ] || { echo 'processes of uid " + uid + " in the box survive KILL' >&2; exit 1; }\n";
    }

    /// Processes outside the box holding a uid of its block, one `<pid> uid=<uid> <comm>` each; empty when there is none.
    List<String> foreignHolders() throws IOException, InterruptedException {
        var r = sh(CONFINED + "uidpids " + uidBase + " " + (uidBase + 999) + " out | while read p u; do echo \"$p uid=$u $(cat /proc/$p/comm 2>/dev/null)\"; done");

        if (r.rc() != 0) {
            throw new IllegalStateException("foreign-holder scan rc=" + r.rc() + ": " + tail(r.stderr()));
        }

        return r.stdout().lines().filter(l -> !l.isBlank()).toList();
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

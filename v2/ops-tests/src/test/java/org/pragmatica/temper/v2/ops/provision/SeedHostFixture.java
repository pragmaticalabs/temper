package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.pragmatica.temper.v2.ops.HermeticProcess;


/// A fake root for `seed-host`: `root/` is the host's `/`, `tools/` holds fake `getent`, `dpkg-query`, `systemctl`, `setpriv`, `mkdir`, `test` and
/// `readlink`; every call of a fake tool and every root-io call is logged OUTSIDE the root (`trace.log`, `rio.log`, `drops.log`), so a refusal can be
/// shown to have made no write call. root-io is wrapped: the wrapper logs the call, and supplies the verbs `symlink` and `remove` (lane-sh-b's) ONLY when
/// the real root-io lacks them, so only `SeedHostLinksTest` depends on the real verbs.
final class SeedHostFixture {
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "provision", "seed-host").toAbsolutePath().normalize();
    /// the one terms reader seed-host asks (C-V284-R1 1): the real program, behind a fake-root wrapper
    static final Path TERMS_PROGRAM = Path.of("..", "temper-terms", "src", "main", "python", "temper-terms").toAbsolutePath().normalize();
    static final Path ROOT_IO = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();
    /// The commit of the fixture's terra source (a one-file repo holding v2/ci/terra-pin = TerraFixture.PIN, made with fixed names and dates, so its sha is a constant): --tip of every apply
    static final String TIP = "8b47bd29c1662b06975e7e30053f4f37f0334eff";
    static final String REV = "cd".repeat(16);
    static final long GIB = 1L << 30;
    static final long MEMTOTAL = 67108864000L;
    static final long ARC_CAP = 4294967296L;
    static final long L = 8589934592L;
    static final long T_L = 3221225472L;
    static final long S = 5368709120L;
    static final long S_MIN = 2147483648L;
    static final long RESERVE = 2214592512L;
    static final long WATERMARK = 167772160L;
    static final long A = 1073741824L;
    static final long DISK_FLOOR = 10737418240L;
    static final long CEILING = MEMTOTAL - ARC_CAP - L - S - RESERVE - WATERMARK;
    static final String UID_T = "1001";
    static final String HOME = "/home/temper";
    /// the wrapper the installer puts in LIB: seed-host only checks it
    /// the data root's one definition in the tree (ops/v2/provision/docker-root)
    static final Path DOCKER_ROOT_SOURCE = Path.of("..", "..", "ops", "v2", "provision", "docker-root").toAbsolutePath().normalize();
    static final String WRAPPER = "usr/local/lib/temper-v2/lib/dockerd-narrow";

    record Out(int rc, String out) {}

    final Path work;
    final Path root;
    final Path tools;
    final Path rioLog;
    final Path drops;
    final Path trace;
    final Path terraSrc;
    String terms = termsText(Map.of());

    SeedHostFixture(Path work) throws IOException {
        this.work = work;
        this.root = work.resolve("root");
        this.tools = work.resolve("tools");
        this.rioLog = work.resolve("rio.log");
        this.drops = work.resolve("drops.log");
        this.trace = work.resolve("trace.log");
        this.terraSrc = work.resolve("terra-src");
        Files.createDirectories(tools);
        Files.writeString(rioLog, "");
        Files.writeString(drops, "");
        Files.writeString(trace, "");
        plant("etc/passwd", "root:x:0:0:root:/root:/bin/bash\ntemper:x:" + UID_T + ":" + UID_T + "::" + HOME + ":/bin/bash\n");
        plant("etc/group", "root:x:0:\ntemper:x:" + UID_T + ":\ndocker:x:999:\n");
        plant("etc/subuid", "temper:100000:65536\n");
        plant("etc/subgid", "temper:100000:65536\n");
        plant("etc/temper/provisioned", "temper " + UID_T + "\n");
        plant("var/lib/fake-dpkg", "uidmap\nslirp4netns\npasst\ndocker-ce=5:29.10.1-1~ubuntu.24.04~noble\ndocker-ce-cli=5:29.10.1-1~ubuntu.24.04~noble\ndocker-ce-rootless-extras=5:29.10.1-1~ubuntu.24.04~noble\n");
        plant("sys/kernel/security/apparmor/profiles", "rootlesskit (enforce)\n");
        // the stock Ubuntu 24.04 shape: the systemd package ships /etc/xdg/systemd/user as a symlink to ../../systemd/user (cloudbb-14, 2026-12-09)
        Files.createDirectories(root.resolve("etc/xdg/systemd"));
        Files.createSymbolicLink(root.resolve("etc/xdg/systemd/user"), Path.of("../../systemd/user"));
        Files.createDirectories(root.resolve("home/temper"));
        plant(WRAPPER, "#!/bin/sh\nexec dockerd \"$@\"\n");
        // the rest of what the stage's skip key is made of (lib/stage-key), as the installer lays it in LIB
        for (var name : List.of("lib/stage-key", "lib/root-io", "lib/busctl-shim/busctl", "provision/seed-host")) {
            plant("usr/local/lib/temper-v2/" + name, Files.readString(Path.of("..", "..", "ops", "v2").resolve(name).toAbsolutePath().normalize()));
        }
        plant("usr/local/lib/temper-v2/terms/temper-terms", "#!/usr/bin/env python3\n");
        // the installed data-root definition (LIB/provision/docker-root, the real file): the one place seed-host takes the rootless docker's data root from
        plant("usr/local/lib/temper-v2/provision/docker-root", Files.readString(DOCKER_ROOT_SOURCE));
        Files.setPosixFilePermissions(root.resolve(WRAPPER), PosixFilePermissions.fromString("rwxr-xr-x"));
        writeTools();
        writeTerms();
        writeMeminfo(MEMTOTAL);
        try {
            makeTerraSource();
            TerraFixture.stage(this, TerraFixture.tar(TerraFixture.PIN), TerraFixture.PIN, TIP, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }

        tighten();
    }

    private void makeTerraSource() throws IOException, InterruptedException {
        Files.createDirectories(terraSrc.resolve("v2/ci"));
        Files.writeString(terraSrc.resolve("v2/ci/terra-pin"), TerraFixture.PIN + "\n");

        var env = List.of("/usr/bin/env", "GIT_AUTHOR_NAME=t", "GIT_AUTHOR_EMAIL=t@t", "GIT_COMMITTER_NAME=t", "GIT_COMMITTER_EMAIL=t@t", "GIT_AUTHOR_DATE=2026-01-01T00:00:00Z",
                          "GIT_COMMITTER_DATE=2026-01-01T00:00:00Z", "/usr/bin/git", "-c", "commit.gpgsign=false", "-C", terraSrc.toString());

        for (var args : List.of(List.of("init", "-q", "-b", "main"), List.of("config", "gc.auto", "0"), List.of("config", "maintenance.auto", "false"), List.of("config", "gc.autoDetach", "false"), List.of("add", "-A"), List.of("commit", "-q", "-m", "terra pin fixture"))) {
            var command = new ArrayList<>(env);

            command.addAll(args);

            var out = run(command);

            if (out.rc() != 0) {
                throw new AssertionError("git " + args + ": " + out);
            }
        }

        var head = run(List.of("/usr/bin/git", "-C", terraSrc.toString(), "rev-parse", "HEAD")).out().strip();

        if (!head.equals(TIP)) {
            throw new AssertionError("the terra source commit is " + head + ", not the constant TIP " + TIP + ": update SeedHostFixture.TIP");
        }

        try (var all = Files.walk(terraSrc)) {
            for (var p : (Iterable<Path>) all::iterator) {
                if (!Files.isSymbolicLink(p)) {
                    strip(p);
                }
            }
        }
    }

    /// The terms file of a fixture host: the fixture's numbers, with `replacements` (a whole-line `key = value` or a `[terms.X]` value) swapped in.
    static String termsText(Map<String, String> replacements) {
        var text = new StringBuilder("schema = 1\nhost = \"cloudbb-11\"\ncontroller = false\nmemtotal = " + MEMTOTAL + "\n\n[m]\nvalue = 0.25\nprovisional = false\nbasis = \"fixture\"\n");
        var values = new TreeMap<String, String>(Map.of("arc_cap", "" + ARC_CAP, "L", "" + L, "t_L", "" + T_L, "S", "" + S, "S_min", "" + S_MIN,
                                                        "reserve", "" + RESERVE, "watermark", "" + WATERMARK, "A", "" + A, "disk_floor", "" + DISK_FLOOR));

        values.putAll(replacements);

        for (var e : values.entrySet()) {
            var v = e.getValue();

            if (v.equals("-")) {
                continue;
            }

            text.append("\n[terms.").append(e.getKey()).append("]\n");
            text.append(v.startsWith("{") ? v.substring(1, v.length() - 1).replace(";", "\n") + "\n" : "value = " + v + "\nprovisional = false\n");
            text.append("measured_in = \"S0\"\nbasis = \"fixture m=0.25\"\n");
        }

        text.append("\n[drift]\nmin_free_kbytes = 67584\nwatermark_scale_factor = 10\n");

        return text.toString();
    }

    /// the host's live /proc/meminfo, as temper-terms reads it
    void writeMeminfo(long memtotalBytes) throws IOException {
        plant("proc/meminfo", "MemTotal:       " + memtotalBytes / 1024 + " kB\nMemFree:        1048576 kB\nKReclaimable:    1024 kB\n");
    }

    void writeTerms() throws IOException {
        Files.writeString(root.resolve("etc/temper/terms"), terms);
    }

    void terms(Map<String, String> replacements) throws IOException {
        terms = termsText(replacements);
        writeTerms();
        tighten();
    }

    void plant(String relative, String content) throws IOException {
        var p = root.resolve(relative);

        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
    }

    void unplant(String relative) throws IOException {
        Files.delete(root.resolve(relative));
    }

    void flag(String name) throws IOException {
        Files.writeString(work.resolve(name), "x");
    }

    void unflag(String name) throws IOException {
        Files.deleteIfExists(work.resolve(name));
    }

    /// A fake cgroup: memory.current and the memory.stat fields the pinned formula reads (IA'': current - (active_file + inactive_file - file_dirty
    /// - file_writeback) - slab_reclaimable).
    void cgroup(String slice, long current, long file, long dirty, long writeback, long slabReclaimable) throws IOException {
        plant("sys/fs/cgroup/" + slice + "/memory.current", current + "\n");
        plant("sys/fs/cgroup/" + slice + "/memory.stat",
              "anon 1\nactive_file " + file + "\ninactive_file 0\nfile_dirty " + dirty + "\nfile_writeback " + writeback + "\nslab_reclaimable " + slabReclaimable + "\n");
        tighten();
    }

    /// pinned = `bytes` exactly (no cache, nothing reclaimable)
    void pinned(String slice, long bytes) throws IOException {
        cgroup(slice, bytes, 0, 0, 0, 0);
    }

    private void tool(String name, String body) throws IOException {
        var p = tools.resolve(name);

        Files.writeString(p, "#!/bin/bash\nWORK=\"$(cd \"$(dirname \"$0\")/..\" && pwd)\"; ROOT=\"$WORK/root\"; TRACE=\"$WORK/trace.log\"\n" + body);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private void writeTools() throws IOException {
        tool("getent", """
                db=$1; name=$2
                case $db in passwd|group) ;; *) exit 1;; esac
                line=$(grep "^$name:" "$ROOT/etc/$db" 2>/dev/null | head -1)
                [ -n "$line" ] || exit 2
                echo "$line"
                """);
        tool("dpkg-query", """
                fmt=; pk=(); rc=0
                while [ $# -gt 0 ]; do
                  case $1 in
                    --show|-W) shift;;
                    -f) fmt=$2; shift 2;;
                    *) pk+=("$1"); shift;;
                  esac
                done
                # the real dpkg-query answers in package-name order, never in argument order (C-SWITCH-R9)
                sorted=$(printf '%s\\n' "${pk[@]}" | LC_ALL=C command -p sort)
                while IFS= read -r p; do
                  [ -n "$p" ] || continue
                  line=$(grep -E "^$p(=|$)" "$ROOT/var/lib/fake-dpkg" 2>/dev/null | head -1)
                  if [ -n "$line" ]; then
                    ver=${line#*=}; [ "$ver" = "$line" ] && ver=1.0
                    out=${fmt//'${db:Status-Abbrev}'/ii }; out=${out//'${Version}'/$ver}; out=${out//'${Package}'/$p}; printf '%b' "$out"
                  else echo "dpkg-query: no packages found matching $p" >&2; rc=1; fi
                done <<< "$sorted"
                exit $rc
                """);
        // the rootless docker of uid temper: work/images.present holds the refs it has; work/pull.fail makes a pull fail; work/docker.down makes `info` fail
        tool("docker", """
                echo "docker $*" >> "$TRACE"
                [ "$1" = -H ] && shift 2
                case "$1" in
                  info) [ -e "$WORK/docker.down" ] && exit 1; exit 0;;
                  pull) [ -e "$WORK/pull.fail" ] && { echo "pull failed" >&2; exit 1; }; echo "$2" >> "$WORK/images.present"; exit 0;;
                  tag) echo "$3" >> "$WORK/images.present"; exit 0;;
                  image) ref=${!#}
                    grep -qx -- "$ref" "$WORK/images.present" 2>/dev/null || { echo "Error: No such image: $ref" >&2; exit 1; }
                    case "$*" in *--format*) echo "[$ref]";; *) echo "[]";; esac
                    exit 0;;
                esac
                exit 0
                """);
        tool("systemctl", """
                echo "systemctl $*" >> "$TRACE"
                case "$*" in
                  *" restart temper-docker"*) echo "32768 49151" > "$WORK/child.range"; echo "$$" > "$WORK/docker.pid"; exit 0;;
                  *"show -p MainPID"*) cat "$WORK/docker.mainpid" 2>/dev/null || echo 0; exit 0;;
                  *daemon-reload*) [ -e "$WORK/systemctl.fail" ] && { echo "systemctl: Failed to reload" >&2; exit 1; }; exit 0;;
                  *ManagedOOMMemoryPressure*)
                    # the effective value, as systemd 255 resolves it: drop-ins of user@.service.d and user@1001.service.d by file name (the specific directory wins a same name),
                    # the later name wins, and a value that is not auto or kill is IGNORED ("Invalid syntax, ignoring")
                    declare -A f; v=auto
                    for d in "$ROOT/etc/systemd/system/user@.service.d" "$ROOT/etc/systemd/system/user@1001.service.d"; do
                      for p in "$d"/*.conf; do [ -e "$p" ] && f[$(basename "$p")]=$p; done
                    done
                    for n in $(printf '%s\n' "${!f[@]}" | sort); do
                      x=$(sed -n 's/^ManagedOOMMemoryPressure=//p' "${f[$n]}" | tail -1)
                      case $x in auto|kill) v=$x;; esac
                    done
                    echo "$v"; exit 0;;
                  show*) cat "$WORK/slice.effective" 2>/dev/null || echo user.slice; exit 0;;
                  restart*) echo temper.slice > "$WORK/slice.effective"; echo "$$" > "$WORK/agent.pid"; [ -e "$WORK/child.range" ] && echo "32768 49151" > "$WORK/child.range"; exit 0;;
                  is-active*user@1001.service*) [ -e "$WORK/usermgr.inactive" ] && { echo inactive; exit 3; }; echo active; exit 0;;
                  is-active*) [ -e "$WORK/agent.active" ] && { echo active; exit 0; }; echo inactive; exit 4;;  # a fresh host: temper-agent is not installed yet, systemd 255 answers 4 "no such unit" (C-SWITCH-R2, seen on cloudbb-14)
                  list-units*) [ -e "$WORK/jobs.loaded" ] && cat "$WORK/jobs.loaded"; exit 0;;
                esac
                exit 0
                """);
        // runs the rest as itself: the test cannot change uid. What it records is the drop.
        tool("setpriv", """
                echo "setpriv $*" >> "$WORK/drops.log"
                [ "$1" = --reuid=temper ] && [ "$2" = --regid=temper ] && [ "$3" = --init-groups ] || { echo "setpriv: bad drop" >&2; exit 1; }
                shift 3
                exec "$@"
                """);
        // the host's outgoing range: `-n` reads work/host.range (the kernel default before any apply), `-p FILE` applies the file's value unless work/sysctl.stuck exists
        tool("sysctl", """
                echo "sysctl $*" >> "$TRACE"
                case "$1" in
                  -n) cat "$WORK/host.range" 2>/dev/null || echo "32768 60999";;
                  -p) [ -e "$WORK/sysctl.stuck" ] && exit 0
                      sed -n 's/^net.ipv4.ip_local_port_range *= *//p' "$2" > "$WORK/host.range";;
                esac
                """);
        // docker's child namespace: work/child.range, the wrapper's value before anything else says
        tool("nsenter", """
                echo "nsenter $*" >> "$TRACE"
                cat "$WORK/child.range" 2>/dev/null || echo "32768 49151"
                """);
        // the real temper-terms program; seed-host adds the fake root's --terms-file and --meminfo-file
        tool("temper-terms", "exec /usr/bin/python3 -I \"" + TERMS_PROGRAM + "\" \"$@\"\n");
        tool("cat", "exec cat \"$@\"\n");
        tool("test", "exec test \"$@\"\n");
        tool("mkdir", "exec mkdir \"$@\"\n");
        tool("readlink", "exec readlink \"$@\"\n");
    }

    /// Installs the script and the wrapped root-io as <work>/ops/v2/provision/seed-host and <work>/ops/v2/lib/root-io (the layout the script derives root-io's
    /// path from, and the seam anchor).
    Path install(Path script) throws IOException {
        var provisionDir = Files.createDirectories(work.resolve("ops/v2/provision"));
        var libDir = Files.createDirectories(work.resolve("ops/v2/lib"));
        var installed = provisionDir.resolve("seed-host");
        var real = libDir.resolve("root-io.real");
        var wrapper = libDir.resolve("root-io");

        Files.copy(script, installed, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(ROOT_IO, real, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(wrapper, wrapperText());

        for (var p : List.of(installed, real, wrapper)) {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        for (var d : List.of(work.resolve("ops"), work.resolve("ops/v2"), provisionDir, libDir, tools, work)) {
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        return installed;
    }

    /// The root-io wrapper: logs `SUB ARGS` (global options dropped) to rio.log, then runs the real one. No verb is stood in for: a missing root-io entry is a red test.
    private static String wrapperText() {
        return """
                #!/bin/bash
                D="$(cd "$(dirname "$0")" && pwd)"; WORK="$D/../../.."
                args=("$@"); i=0
                while [ $i -lt $# ]; do
                  case ${args[$i]} in
                    --root|--seam-anchor|--seam-uid|--trust|--seam-swap|--seam-term-after) i=$((i+2));;
                    --plan) i=$((i+1));;
                    *) break;;
                  esac
                done
                sub=${args[$i]}; rest=("${args[@]:$((i+1))}")
                echo "$sub ${rest[*]}" >> "$WORK/rio.log"
                # a test cannot name uid temper: where root-io has the owner seam, the listed owner is this user (a root-io without it is run as it is)
                own=(); grep -q -e '--seam-owner' "$D/root-io.real" && own=(--seam-owner "$(id -u)")
                exec "$D/root-io.real" "${own[@]}" "$@"
                """;
    }

    static String uid() throws IOException, InterruptedException {
        return run(List.of("id", "-u")).out().trim();
    }

    List<String> seam() throws IOException, InterruptedException {
        return List.of("--root", root.toString(), "--tools", tools.toString(), "--seam-anchor", work.toString(), "--seam-uid", uid());
    }

    /// `seed-host apply` with the fixture's tip, rev and the seam; `extra` follows, so a repeated option overrides (the last one wins).
    Out apply(String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString(), "apply", "--tip", TIP, "--src", terraSrc.toString(), "--terra-tar",
                                                    "/srv/temper/incoming/" + TerraFixture.name(TerraFixture.PIN), "--release-record", "/srv/temper/incoming/RELEASE-RECORD"));

        command.addAll(seam());
        command.addAll(List.of(extra));
        tighten();

        return run(command);
    }

    Out unseed(String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString(), "unseed"));

        command.addAll(seam());
        command.addAll(List.of(extra));
        tighten();

        return run(command);
    }

    /// `seed-host apply` WITHOUT the frozen Terra arguments: what a caller that forgot them runs
    Out applyBare(String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString(), "apply", "--tip", TIP));

        command.addAll(seam());
        command.addAll(List.of(extra));
        tighten();

        return run(command);
    }

    /// A refusal: rc 3, the root byte-identical to `before`, no write call to root-io and no drop to uid temper.
    void assertRefused(Out out, Map<String, String> before) throws Exception {
        org.assertj.core.api.Assertions.assertThat(out.rc()).as(out.out()).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(snapshot()).isEqualTo(before);
        org.assertj.core.api.Assertions.assertThat(writeCalls(0)).isEmpty();
        org.assertj.core.api.Assertions.assertThat(writingDrops(0)).as("a refused run runs only read-only commands as temper").isEmpty();
    }

    /// `seed-host table [--through S]`: the one write table, `id stage kind path` per line (`<T>`, `<home>` and `<docker-root>` unexpanded).
    List<String[]> table(String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString(), "table"));

        command.addAll(List.of(extra));

        var out = run(command);

        if (out.rc() != 0) {
            throw new AssertionError("table failed: " + out);
        }

        var rows = new ArrayList<String[]>();

        for (var line : out.out().split("\n")) {
            if (!line.isBlank()) {
                rows.add(line.trim().split("\\s+"));
            }
        }

        return rows;
    }

    Out raw(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(SCRIPT).toString()));

        command.addAll(List.of(args));
        tighten();

        return run(command);
    }

    /// the physical path of a table path: `<T>` the fixture's uid, `<home>` its home, below the fake root
    Path physical(String logical) {
        return root.resolve(logical.replace("<pin12>", TerraFixture.PIN.substring(0, 12)).replace("<T>", UID_T).replace("<home>", HOME).replace("<docker-root>", dockerRoot()).substring(1));
    }

    /// the data root's one definition, as the fixture's LIB holds it
    static String dockerRoot() {
        try {
            return Files.readString(DOCKER_ROOT_SOURCE).strip();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    String logical(String tablePath) {
        return tablePath.replace("<pin12>", TerraFixture.PIN.substring(0, 12)).replace("<T>", UID_T).replace("<home>", HOME).replace("<docker-root>", dockerRoot());
    }

    /// the expanded logical paths of table rows, one per row
    List<String> tablePaths(List<String[]> table) {
        return table.stream().map(r -> logical(r[3])).toList();
    }

    /// the paths and every ancestor directory of each: what a run may touch (mkdir -p of a parent is part of landing the row)
    static TreeSet<String> withAncestors(List<String> paths) {
        var all = new TreeSet<String>();

        for (var p : paths) {
            for (var q = Path.of(p); q != null && !q.toString().equals("/"); q = q.getParent()) {
                all.add(q.toString());
            }
        }

        return all;
    }

    String rioLog() throws IOException {
        return Files.readString(rioLog);
    }

    /// the root-io calls that can change the host: `sub args` lines of rio.log from line `from` on
    List<String> writeCalls(int from) throws IOException {
        var calls = new ArrayList<String>();
        var lines = rioLog().split("\n");

        for (var i = from; i < lines.length; i++) {
            var sub = lines[i].split(" ", 2)[0];

            if (List.of("write", "mkdir", "symlink", "remove", "ledger-append", "install-from-commit", "install-terra").contains(sub)) {
                calls.add(lines[i]);
            }
        }

        return calls;
    }

    /// the logs of the runs so far are emptied: the next run is read alone
    void resetLogs() throws IOException {
        for (var log : List.of(rioLog, drops, trace)) {
            Files.writeString(log, "");
        }
    }

    int rioLines() throws IOException {
        var text = rioLog();

        return text.isEmpty() ? 0 : text.split("\n").length;
    }

    /// the systemctl calls of the run so far, one `systemctl ARGS` line each
    List<String> systemctlCalls() throws IOException {
        return Files.readAllLines(trace).stream().filter(l -> !l.isBlank()).toList();
    }

    /// a reboot: the kernel's range is the default again and user@T is back in its default slice (what unseed leaves in place until then)
    void reboot() throws IOException {
        Files.writeString(work.resolve("host.range"), "32768 60999\n");
        Files.writeString(work.resolve("slice.effective"), "user.slice\n");
        Files.deleteIfExists(work.resolve("child.range"));
    }

    /// the whole trace of fake-tool calls, one text
    String trace() throws IOException {
        return Files.readString(trace);
    }

    List<String> restarts() throws IOException {
        return systemctlCalls().stream().filter(l -> l.startsWith("systemctl restart")).toList();
    }

    /// the commands a run may run as temper without changing anything: an ALLOW-list, so a `rm`, `ln`, `chmod`, `systemctl --user restart` or docker call fails by name
    static final java.util.Set<String> READ_ONLY_DROPS = java.util.Set.of("test", "cat");

    /// the tool a drop line runs: `setpriv --reuid=temper --regid=temper --init-groups TOOL ARGS`
    static String dropVerb(String line) {
        return Path.of(line.split(" ")[4]).getFileName().toString();
    }

    /// the drop lines from line `from` on whose tool is not on the read-only list
    List<String> writingDrops(int from) throws IOException {
        var lines = dropLines();

        return lines.subList(from, lines.size()).stream().filter(l -> !READ_ONLY_DROPS.contains(dropVerb(l)) && !isDocker(l)).toList();
    }

    /// a drop that runs temper's docker: its reads (`info`, `image inspect`) and its writes (`pull`, `tag`, into the table's `<docker-root>`) are asserted by `SeedHostPinnedImagesTest`, not by the file-write table
    static boolean isDocker(String line) {
        return dropVerb(line).equals("docker");
    }

    /// the `pull` and `tag` calls of temper's docker from drop line `from` on
    List<String> dockerWrites(int from) throws IOException {
        var lines = dropLines();

        return lines.subList(from, lines.size()).stream().filter(l -> isDocker(l) && (l.contains(" pull ") || l.contains(" tag "))).toList();
    }

    List<String> dropLines() throws IOException {
        return Files.readAllLines(drops).stream().filter(l -> !l.isBlank()).toList();
    }

    List<String> ledgerLines() throws IOException {
        var p = root.resolve("etc/temper/ledger");

        return Files.exists(p) ? Files.readAllLines(p) : List.of();
    }

    static String md5(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    String installedMd5(String relative) throws Exception {
        return md5(Files.readString(root.resolve(relative)));
    }

    /// a plausible `provision` ledger line, for a host whose ledger exists before seed-host runs
    static String ledgerLine(String act) {
        return "2026-12-07T10:00:00Z " + act + " " + "11".repeat(16) + " " + "22".repeat(16) + " " + REV + " " + TIP;
    }

    /// root-io refuses a path that is group- or other-writable, and the test process may run under umask 002: every file and directory under the root loses those bits (the
    /// other bits stay as a test set them).
    void tighten() throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                strip(d);

                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path p, BasicFileAttributes a) throws IOException {
                if (!a.isSymbolicLink()) {
                    strip(p);
                }

                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void strip(Path p) throws IOException {
        var perms = Files.getPosixFilePermissions(p);

        if (perms.removeAll(java.util.Set.of(java.nio.file.attribute.PosixFilePermission.GROUP_WRITE, java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE))) {
            Files.setPosixFilePermissions(p, perms);
        }
    }

    /// Everything makes writable again, so JUnit can delete a tree the script left read-only (the 0555 seed directory).
    void relax() throws IOException {
        relax(work);
    }

    private static void relax(Path p) throws IOException {
        if (Files.isSymbolicLink(p)) {
            return;
        }

        if (Files.isDirectory(p)) {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));

            try (var s = Files.list(p)) {
                for (var child : (Iterable<Path>) s::iterator) {
                    relax(child);
                }
            }
        }
    }

    /// Every file, directory and link under the root with its type, mode and bytes: two equal snapshots are a byte-identical root.
    Map<String, String> snapshot() throws IOException {
        var m = new TreeMap<String, String>();

        tighten();

        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                m.put(root.relativize(d).toString(), "dir " + PosixFilePermissions.toString(Files.getPosixFilePermissions(d)));

                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path p, BasicFileAttributes a) throws IOException {
                var rel = root.relativize(p).toString();

                if (a.isSymbolicLink()) {
                    m.put(rel, "link " + Files.readSymbolicLink(p));
                } else {
                    m.put(rel, "file " + PosixFilePermissions.toString(Files.getPosixFilePermissions(p)) + " " + Files.readString(p));
                }

                return FileVisitResult.CONTINUE;
            }
        });

        return m;
    }

    /// The entries of `after` that are not in `before` or differ: the paths a run changed (files, links and directories alike).
    static TreeSet<String> changed(Map<String, String> before, Map<String, String> after) {
        var paths = new TreeSet<String>();

        after.forEach((k, v) -> {
            if (!v.equals(before.get(k))) {
                paths.add(k);
            }
        });
        before.keySet().stream().filter(k -> !after.containsKey(k)).forEach(paths::add);

        return paths;
    }

    static Out run(List<String> command) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("seed-host-out", ".txt");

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
}

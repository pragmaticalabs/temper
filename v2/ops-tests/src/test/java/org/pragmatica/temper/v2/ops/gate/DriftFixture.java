package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;


/// A host in a box for `drift-read`: a fake root (`DRIFT_ROOT`, marked `.fake-root`) holding /proc, /etc, the mounts' trees and the
/// gate's inputs, and a tool directory (`DRIFT_BIN`) of canned `sudo`, `ss`, `pkcheck` ... answers plus logging `setpriv` and `find`.
/// Nothing runs as another uid: every directory of the root is read-only to the test user (so `access(W_OK)` answers no), and what
/// an arm plants is made writable, or setuid, on purpose. Two subjects live side by side, `tpc` (2999, the baseline's) and `temper`
/// (2001); [#subject] makes one of them the owner of its `/run/user/<uid>` socket and cgroup subtree.
final class DriftFixture implements AutoCloseable {
    static final int TEMPER = 2001;
    static final int TPC = 2999;
    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final String REV = "0123456789abcdef0123456789abcdef";
    private static final String INIT_NS = "user:[4026531837]";

    final Path base;
    final Path root;
    final Path bin;
    final Path ans;
    /// Where each user manager's cgroup lives, `%1$d` the uid: S0 C2(a), under `temper.slice`. A test moves it with [#managersAt].
    static final String C2A_MANAGER = "sys/fs/cgroup/temper.slice/user@%1$d.service";
    private String managerAt = C2A_MANAGER;
    private int subject = TPC;
    private boolean homeSearchable;
    private String binFirst = "";

    interface Step {
        void run() throws Exception;
    }

    private DriftFixture(Path base) {
        this.base = base;
        root = base.resolve("root");
        bin = base.resolve("bin");
        ans = base.resolve("ans");
    }

    static DriftFixture create() throws Exception {
        var f = new DriftFixture(Files.createTempDirectory("drift-box"));

        f.populate();
        f.lock();

        return f;
    }

    // ---- building the box ------------------------------------------------------------------------------------
    private void populate() throws Exception {
        Files.createDirectories(ans);
        Files.createDirectories(bin);
        put(".fake-root", "");
        put("etc/passwd",
            "root:x:0:0::/root:/bin/sh\ntemper:x:2001:2001::/home/temper:/bin/sh\naether:x:2002:2002::/home/aether:/usr/sbin/nologin\ntpc:x:2999:2999::/home/tpc:/bin/sh\n");
        put("etc/group",
            "root:x:0:\ntemper:x:2001:\naether:x:2002:\ndocker:x:998:\nsystemd-journal:x:997:\ntpc:x:2999:\n");
        for (var f : List.of("usr/bin/docker",
                             "usr/bin/systemctl",
                             "usr/bin/systemd-run",
                             "usr/local/lib/temper-v2/provision/seed-host",
                             "usr/local/lib/temper-v2/gate/temper-gate",
                             "usr/local/lib/temper-v2/gate/lib/drift-read",
                             "usr/local/lib/temper-v2/gate/v1-closed")) {
            put(f, "#!/bin/sh\n");
        }
        put("usr/local/lib/temper-v2/gate/lib/user-manager-cgroup", Files.readString(GateScripts.LIB.resolve("user-manager-cgroup")));

        put("etc/temper/host-gates.rows", "rows\n");
        put("etc/temper/terms", "terms\n");
        put("usr/local/lib/temper-v2/gate/lib/ledger_form.py", Files.readString(GateScripts.LIB.resolve("ledger_form.py")));
        writeLedger(REV);
        put("snap/core20/2922/usr/bin/su", "su");
        chmod("4755", "snap/core20/2922/usr/bin/su");
        put("home/aether/.keep", "");
        put("etc/shadow",
            "root:*:19000:0:99999:7:::\ntemper:!:19000:0:99999:7:::\naether:!:19000:0:99999:7:::\ntpc:!:19000:0:99999:7:::\n");
        put("var/lib/systemd/linger/.keep", "");
        put("var/spool/cron/crontabs/.keep", "");
        put("var/spool/cron/atjobs/.keep", "");
        put("run/user/2001/.keep", "");
        put("run/user/2999/.keep", "");
        put("run/systemd/.keep", "");
        put("run/temper/.keep", "");
        put("sys/fs/cgroup/.keep", "");
        for (var uid : List.of(TEMPER, TPC)) {
            put(manager(uid) + "/x", "");
            put(manager(uid) + "/app.slice/a.service/y", "");
            socket("run/user/%d/bus".formatted(uid));
            process(100 + (uid == TPC
                           ? 100
                           : 0),
                    uid,
                    "%d".formatted(uid),
                    "0000000000000000",
                    "/user.slice/user-%d.slice/user@%d.service/app.slice/a.service".formatted(uid, uid),
                    INIT_NS);
        }

        socket("run/systemd/notify");
        Files.createDirectories(root.resolve("proc/1/ns"));
        Files.createSymbolicLink(root.resolve("proc/1/ns/user"), Path.of(INIT_NS));
        mounts("""
               1 0 8:1 / / rw - ext4 /dev/sda1 rw
               2 1 0:5 / /proc rw - proc proc rw
               3 1 0:6 / /sys rw - sysfs sysfs rw
               4 3 0:7 / /sys/fs/cgroup rw - cgroup2 cgroup2 rw
               5 1 0:8 / /run rw - tmpfs tmpfs rw
               6 5 0:9 / /run/user/2001 rw - tmpfs tmpfs rw
               7 1 8:2 / /usr/local rw - ext4 /dev/sda2 rw
               8 1 7:1 / /snap/core20/2922 ro - squashfs /dev/loop1 ro
               9 1 0:10 / /var/lib/docker/overlay2/x/merged rw - overlay overlay rw
               """);
        answers();
        tools();
    }

    private void answers() throws IOException {
        for (var user : List.of("temper", "tpc")) {
            var uid = user.equals("temper")
                      ? TEMPER
                      : TPC;

            Files.writeString(ans.resolve("id." + user), user + "\n");
            Files.writeString(ans.resolve("sudoU." + user),
                              "Matching Defaults entries for %s on h:\n    env_reset\n\nUser %s may run the following commands on h:\n    (root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n".formatted(user,
                                                                                                                                                                                                    user));
            Files.writeString(ans.resolve("sudon." + uid),
                              "User %s may run the following commands on h:\n    (root) NOPASSWD: /usr/local/lib/temper-v2/gate/temper-gate\n".formatted(user));
            Files.writeString(ans.resolve("passwd." + user), user + " L 2026-12-01 0 99999 7 -1\n");
        }

        Files.writeString(ans.resolve("id.aether"), "aether\n");
        Files.writeString(ans.resolve("idn.aether"), "2002\n");
        Files.writeString(ans.resolve("sudoU.aether"), "User aether is not allowed to run sudo on h.\n");
        Files.writeString(ans.resolve("ss-tcp"),
                          "State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\nLISTEN 0 128 0.0.0.0:22 0.0.0.0:* users:((\"sshd\",pid=1,fd=3))\nLISTEN 0 128 *:7070 *:* users:((\"java\",pid=5,fd=9))\n");
        Files.writeString(ans.resolve("ss-unix"),
                          "Netid State Recv-Q Send-Q Local Address:Port Peer Address:Port Process\nu_str LISTEN 0 4096 /run/systemd/private 111 * 0 users:((\"systemd\",pid=1,fd=4))\n");
        Files.writeString(ans.resolve("ss-xl"),
                          "Netid State Recv-Q Send-Q Local Address:Port Peer Address:Port\nu_str LISTEN 0 10 @/tmp/dbus-abc 222 * 0\n");
        Files.writeString(ans.resolve("getcap"), "");
        Files.writeString(ans.resolve("pkaction"),
                          "org.freedesktop.login1.set-self-linger\norg.freedesktop.login1.inhibit-delay-shutdown\norg.freedesktop.systemd1.manage-units\n");
        Files.writeString(ans.resolve("pk.org.freedesktop.login1.set-self-linger"), "0");
        Files.writeString(ans.resolve("pk.org.freedesktop.login1.inhibit-delay-shutdown"), "0");
        Files.writeString(ans.resolve("sessions"), "");
        Files.writeString(ans.resolve("units"), "ssh.service loaded active running OpenBSD Secure Shell server\n");
        Files.writeString(ans.resolve("show"),
                          "ExecStart={ path=/usr/bin/docker ; argv[]=/usr/bin/docker ; }\nFragmentPath=/etc/systemd/system/ssh.service\nDropInPaths=\n\n");
        Files.writeString(ans.resolve("atq"), "");
    }

    private void tools() throws IOException {
        var a = ans.toString();

        // `id -Gn <user>` answers the names (id.<user>), `id -G <user>` the numbers (idn.<user>)
        tool("id", "if [ \"$1\" = -G ]; then cat '%1$s'/idn.\"$2\"; else cat '%1$s'/id.\"$2\"; fi".formatted(a));
        tool("sudo",
             ("if [ \"$1\" = -l ] && [ \"$2\" = -U ]; then f='%1$s'/sudoU.\"$3\"; if [ -f \"$f\" ]; then cat \"$f\"; else echo \"User $3 is not allowed to run sudo on h.\"; fi; "
              + "else cat '%1$s'/sudon.\"$FAKE_UID\"; fi").formatted(a));
        // `getent passwd <name|uid>` answers getent.passwd.<key> (a line) or "not found" (2), as the real one does for an unknown key
        tool("getent", "f='%1$s'/getent.\"$1\".\"$2\"; if [ -f \"$f\" ]; then cat \"$f\"; else exit 2; fi".formatted(a));
        tool("ss",
             "case \"$1\" in -ltnp) cat '%1$s'/ss-tcp;; -lxp) cat '%1$s'/ss-unix;; -xl) cat '%1$s'/ss-xl;; esac".formatted(a));
        tool("getcap", "cat '%s'/getcap".formatted(a));
        tool("pkaction", "cat '%s'/pkaction".formatted(a));
        tool("pkcheck", "f='%s'/pk.\"$2\"; if [ -f \"$f\" ]; then exit \"$(cat \"$f\")\"; fi; exit 1".formatted(a));
        tool("passwd", "cat '%s'/passwd.\"$2\"".formatted(a));
        tool("loginctl", "cat '%s'/sessions".formatted(a));
        tool("systemctl",
             // `--type=service` lists services only, as the real one does: a script that asks for it never sees a .socket. `show`
             // answers, as the real one does, only for the units it is asked about: a block of the answer file that carries an `Id=`
             // line is printed only when that unit is among the arguments; a block without one is always printed.
             ("echo \"$*\" >> '%1$s'/systemctl.log; case \"$1\" in list-units) case \"$*\" in *--type=service*) grep '[.]service ' '%1$s'/units;; *) cat '%1$s'/units;; esac;; "
             + "show) shift; names=\" \"; for a in \"$@\"; do names=\"$names$a \"; done; "
             + "awk -v names=\"$names\" 'BEGIN { RS = \"\"; ORS = \"\\n\\n\" } { id = \"\"; if (match($0, /(^|\\n)Id=[^\\n]*/)) { id = substr($0, RSTART, RLENGTH); sub(/^\\n?Id=/, \"\", id) } if (id == \"\" || index(names, \" \" id \" \")) print }' '%1$s'/show;; esac").formatted(a));
        tool("atq", "cat '%s'/atq".formatted(a));
        tool("setpriv",
             ("echo \"$1 $2 $3 $4\" >> '%1$s'/setpriv.log\nwhile [ \"${1#--}\" != \"$1\" ]; do case \"$1\" in --reuid=*) export FAKE_UID=\"${1#--reuid=}\";; esac; shift; done\n"
              + "h='%2$s'/home/aether\n"  // the uid may not enter aether's home: closed for the length of its command, root's reads are not
              + "hm=; if [ ! -f '%1$s'/home-searchable ] && [ -d \"$h\" ]; then hm=$(/usr/bin/stat -c %%a \"$h\"); chmod 000 \"$h\"; fi\n"
              // a file opened for ONE uid (chmodOnlyFor) is writable to that uid alone: for any other uid its write bits are off for the length of the command
              + "undo=; if [ -n \"${FAKE_UID:-}\" ] && [ -f '%1$s'/open-for ]; then while read -r u p; do f='%2$s'\"$p\"; if [ \"$u\" != \"$FAKE_UID\" ] && [ -e \"$f\" ]; then undo=\"$undo $(/usr/bin/stat -c %%a \"$f\"):$f\"; chmod a-w \"$f\"; fi; done < '%1$s'/open-for; fi\n"
              + "\"$@\"; rc=$?\n"
              + "if [ -n \"$hm\" ]; then chmod \"$hm\" \"$h\"; fi\n"
              + "for x in $undo; do chmod \"${x%%:*}\" \"${x#*:}\"; done\n"
              + "exit $rc").formatted(a, root));
        tool("find",
             ("echo \"$*\" >> '%s'/find.log\n"
              + "if [ -z \"${FAKE_UID:-}\" ] && [ -d \"$1/home/aether\" ]; then\n"  // root's find: root enters what the uid may not
              + "  m=$(/usr/bin/stat -c %%a \"$1/home/aether\"); chmod 755 \"$1/home/aether\"\n"
              + "  /usr/bin/find \"$@\"; rc=$?; chmod \"$m\" \"$1/home/aether\"; exit $rc\n"
              + "fi\nexec /usr/bin/find \"$@\"").formatted(a));
    }

    void tool(String name, String body) throws IOException {
        var file = bin.resolve(name);

        Files.writeString(file, "#!/bin/bash\nPATH=/usr/bin:/bin\n" + body + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    void removeTool(String name) throws IOException {
        Files.delete(bin.resolve(name));
    }

    void answer(String name, String content) throws IOException {
        Files.writeString(ans.resolve(name), content);
    }

    void resetLogs() throws IOException {
        Files.deleteIfExists(ans.resolve("setpriv.log"));
        Files.deleteIfExists(ans.resolve("find.log"));
        Files.deleteIfExists(ans.resolve("systemctl.log"));
    }

    String log(String name) throws IOException {
        return Files.exists(ans.resolve(name))
               ? Files.readString(ans.resolve(name))
               : "";
    }

    // ---- state an arm changes --------------------------------------------------------------------------------
    void put(String rel, String content) throws IOException {
        var file = root.resolve(rel);

        Files.createDirectories(file.getParent());
        Files.deleteIfExists(file);
        Files.writeString(file, content);
    }

    void socket(String rel) throws Exception {
        var file = root.resolve(rel);

        Files.createDirectories(file.getParent());
        Files.deleteIfExists(file);
        exec(List.of("/usr/bin/python3",
                     "-c",
                     "import os,socket,sys;os.chdir(sys.argv[1]);socket.socket(socket.AF_UNIX).bind(sys.argv[2])",
                     file.getParent().toString(),
                     file.getFileName().toString()));
    }

    void chmod(String mode, String rel) throws Exception {
        exec(List.of("/bin/chmod",
                     mode,
                     root.resolve(rel).toString()));
    }

    /// `chmod mode rel`, and the file is writable to `uid` ALONE: the fake setpriv switches the write bits off for every other uid while it
    /// runs a command (the runner owns every file of the fake root, so without this each uid's kernel answer would be the same).
    void chmodOnlyFor(int uid, String mode, String rel) throws Exception {
        chmod(mode, rel);
        var list = ans.resolve("open-for");

        Files.writeString(list, (Files.exists(list) ? Files.readString(list) : "") + uid + " /" + rel + "\n");
    }

    void mounts(String mountinfo) throws IOException {
        put("proc/self/mountinfo", mountinfo);
    }

    /// The ledger's one line in the grammar of `ledger_form.py`: `<UTC> <act> <md5 rows> <md5 terms> <rev> <sha>` (C-134N 3). Field 3 folds in the box's
    /// etc/temper/exceptions when it holds bytes (C-SWITCH-R10c1), as the act that installed it writes it: call again after an exceptions edit.
    void writeLedger(String rev) throws Exception {
        put("etc/temper/ledger", ledgerLine(rev) + "\n");
    }

    String ledgerLine(String rev) throws Exception {
        return "2026-12-01T00:00:00Z first-act %s %s %s %s".formatted(rowsDigest(), md5("terms\n"), rev, SHA);
    }

    /// Field 3, computed here independently of `ledger_form.rows_digest`: md5(rows) when exceptions are absent or empty, else
    /// md5(rows + "\0temper-exceptions\0" + exceptions) (C-SWITCH-R10c1).
    private String rowsDigest() throws Exception {
        var exceptions = root.resolve("etc/temper/exceptions");
        var rows = "rows\n".getBytes();
        var digest = MessageDigest.getInstance("MD5");

        digest.update(rows);
        if (Files.exists(exceptions) && Files.size(exceptions) > 0) {
            digest.update("\0temper-exceptions\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            digest.update(Files.readAllBytes(exceptions));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /// A pid of the uid: its status, cgroup and user-namespace link.
    void process(int pid, int uid, String groups, String capEff, String cgroup, String userNs) throws IOException {
        put("proc/%d/status".formatted(pid),
            "Name:\tsleep\nUid:\t%1$d\t%1$d\t%1$d\t%1$d\nGid:\t%1$d\t%1$d\t%1$d\t%1$d\nGroups:\t%2$s\nCapInh:\t0000000000000000\nCapPrm:\t0000000000000000\nCapEff:\t%3$s\nCapAmb:\t0000000000000000\n".formatted(uid,
                                                                                                                                                                                                                  groups,
                                                                                                                                                                                                                  capEff));
        put("proc/%d/cgroup".formatted(pid), "0::" + cgroup + "\n");
        Files.createDirectories(root.resolve("proc/%d/ns".formatted(pid)));
        Files.deleteIfExists(root.resolve("proc/%d/ns/user".formatted(pid)));
        Files.createSymbolicLink(root.resolve("proc/%d/ns/user".formatted(pid)),
                                 Path.of(userNs));
    }

    /// A pid of the uid in init's user namespace holding one capability set (`CapPrm` or `CapAmb`) and no effective one.
    void processWithCap(int pid, String set) throws IOException {
        process(pid,
                TEMPER,
                "2001",
                "0000000000000000",
                "/user.slice/user-2001.slice/user@2001.service/a.service",
                "user:[4026531837]");
        var status = root.resolve("proc/%d/status".formatted(pid));

        Files.writeString(status,
                          Files.readString(status).replace(set + ":\t0000000000000000", set + ":\t0000000000000020"));
    }

    static String md5(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(text.getBytes()));
    }

    /// Runs `step` with the whole root writable, then locks it again.
    void mutate(Step step) throws Exception {
        unlock();
        try {
            step.run();
        } finally {
            lock();
        }
    }

    void subject(int uid) throws Exception {
        subject = uid;
        mutate(() -> {});
    }

    /// The aether account under `uid` instead of 2002: with the test user's own uid, a file the test creates is "owned by aether".
    void aetherIsUid(int uid) throws Exception {
        mutate(() -> put("etc/passwd", Files.readString(root.resolve("etc/passwd")).replace("aether:x:2002:2002", "aether:x:%d:2002".formatted(uid))));
    }

    void homeSearchable(boolean searchable) throws Exception {
        homeSearchable = searchable;
        mutate(() -> {});
    }

    // ---- locking ---------------------------------------------------------------------------------------------
    private void lock() throws Exception {
        walk(root, true);
        for (var uid : List.of(TEMPER, TPC)) {
            var own = uid == subject;
            var cg = root.resolve(manager(uid));

            if (own) {
                grantTheSubtree(cg);
            }
            setMode(root.resolve("run/user/%d/bus".formatted(uid)),
                    own
                    ? "rwxr-xr-x"
                    : "r-xr-xr-x");
        }

        var runTemper = root.resolve("run/temper");

        if (Files.isDirectory(runTemper, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {  // an arm may have removed it, or made it a file or a link
            setMode(runTemper, "rwxr-xr-x");  // root's own directory: drift-read writes its root-only files there
        }
        // aether's home is readable to the script (it plays root); the uid's own probes see it closed (the fake setpriv closes it
        // for their duration), unless the arm opens it: root reads what the uid may not enter
        setMode(root.resolve("home/aether"), "rwxr-xr-x");
        if (homeSearchable) {
            Files.writeString(ans.resolve("home-searchable"), "");
        } else {
            Files.deleteIfExists(ans.resolve("home-searchable"));
        }
    }

    /// The uid's own manager is delegated to it: every directory and file of the subtree is writable by the (test) user.
    private void grantTheSubtree(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            setMode(path, "rwxr-xr-x");
            try (Stream<Path> children = Files.list(path)) {
                for (var child : children.toList()) {
                    grantTheSubtree(child);
                }
            }
        } else {
            setMode(path, "rw-r--r--");
        }
    }

    String manager(int uid) {
        return managerAt.formatted(uid);
    }

    /// Both users' managers move to `template` (`%1$d` the uid), the old location gone: the A1 inputs (the old user.slice path).
    void managersAt(String template) throws Exception {
        mutate(() -> {
            for (var uid : List.of(TEMPER, TPC)) {
                deleteTree(root.resolve(manager(uid)));
            }
            managerAt = template;
            for (var uid : List.of(TEMPER, TPC)) {
                put(manager(uid) + "/x", "");
            }
        });
    }

    private static void deleteTree(Path path) throws IOException {
        try (Stream<Path> all = Files.walk(path)) {
            for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    private void unlock() throws Exception {
        walk(root, false);
    }

    private void walk(Path path, boolean lock) throws IOException {
        if (Files.isSymbolicLink(path)) {
            return;
        }

        if (Files.isDirectory(path)) {
            setMode(path, "rwxr-xr-x");
            try (Stream<Path> children = Files.list(path)) {
                for (var child : children.toList()) {
                    walk(child, lock);
                }
            }

            setMode(path,
                    lock
                    ? "r-xr-xr-x"
                    : "rwxr-xr-x");
        } else if (Files.isRegularFile(path) && !special(path)) {
            setMode(path,
                    lock
                    ? "r--r--r--"
                    : "rw-r--r--");
        } else if (!lock && !Files.isRegularFile(path)) {
            setMode(path, "rwxr-xr-x");
        }
    }

    private static boolean special(Path file) throws IOException {
        return ((Integer) Files.getAttribute(file, "unix:mode") & 07000) != 0;
    }

    private static void setMode(Path path, String mode) throws IOException {
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
    }

    // ---- running ---------------------------------------------------------------------------------------------
    Map<String, String> env() throws IOException {
        return Map.of("DRIFT_ROOT", root.toString(), "DRIFT_BIN", binFirst + bin, "DRIFT_INSTALL_WRITES",
                      Files.exists(GateScripts.INSTALL_WRITES) ? Files.readString(GateScripts.INSTALL_WRITES) : "");  // no table: S3 answers unread
    }

    /// A tool directory searched before the box's own (`DRIFT_BIN=<dir>:<bin>`).
    void binFirst(Path dir) {
        binFirst = dir + ":";
    }

    GateScripts.Out compare() throws Exception {
        return GateScripts.run(List.of(GateScripts.DRIFT_READ.toString()),
                               env());
    }

    GateScripts.Out run(String... args) throws Exception {
        var command = new java.util.ArrayList<String>();

        command.add(GateScripts.DRIFT_READ.toString());
        command.addAll(List.of(args));

        return GateScripts.run(command, env());
    }

    /// The P-11 flow: the script takes the baseline as `tpc`, the owner installs it, and the subject becomes `temper`.
    void takeBaseline() throws Exception {
        subject(TPC);
        var out = run("take", "tpc", REV);

        if (out.rc() != 0) {
            throw new AssertionError("take failed: " + out);
        }

        mutate(() -> put("etc/temper/drift-baseline.json", out.out()));
        subject(TEMPER);
    }

    /// The root-only (0600) file `drift-read` writes under `/run/temper` for class `cls`: the names it holds back from stdout.
    Path rootOnly(String cls) {
        return root.resolve("run/temper/drift-read." + cls);
    }

    String baseline() throws IOException {
        return Files.readString(root.resolve("etc/temper/drift-baseline.json"));
    }

    void exec(List<String> command) throws Exception {
        var out = GateScripts.run(command, Map.of());

        if (out.rc() != 0) {
            throw new AssertionError(command + " -> " + out);
        }
    }

    @Override
    public void close() throws Exception {
        unlock();
        try (Stream<Path> all = Files.walk(base)) {
            for (var p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}

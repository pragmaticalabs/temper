package org.pragmatica.temper.v2.ops.provision;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.sun.net.httpserver.HttpServer;
import org.pragmatica.temper.v2.ops.HermeticProcess;
import org.pragmatica.temper.v2.ops.TarFixture;
import org.pragmatica.temper.v2.ops.TarFixture.E;


/// A fake root for `temper-provision`: `root/` is the host's `/`, `tools/` holds fake `getent`, `useradd`, `apt-get` and the rest
/// (each acts on `$PROVISION_ROOT` and appends to `trace.log` OUTSIDE the root, so a refusal can be shown to leave the root
/// byte-identical), `src/` is a one-commit git checkout holding G1-G4's installed files as stand-ins.
/// Every fake tool prints the flags the real one has under `--help`; `without(tool, flag)` removes one, to test the preflight.
final class ProvisionFixture {
    static final Path SCRIPT = Path.of("..", "..", "ops", "v2", "provision", "temper-provision").toAbsolutePath().normalize();
    static final Path ROOT_IO = Path.of("..", "..", "ops", "v2", "lib", "root-io").toAbsolutePath().normalize();
    static final Path INSTALL_WRITES = Path.of("..", "..", "ops", "v2", "lib", "install-writes").toAbsolutePath().normalize();
    static final String TERMS_PROGRAM = "v2/temper-terms/src/main/python/temper-terms";
    static final String DIGEST = "ab".repeat(32);
    /// the login key file as the script names it: a path inside the root, read through root-io
    static final String KEY_ARG = "/login.pub";
    static final String HOST = "cloudbb-11";
    static final String TERMS = "# fixture terms (test only)\nschema = 1\nhost = \"cloudbb-11\"\n";
    /// #501 F1: the provisioner runs the commit's temper-terms check_candidate on the terms blob before any write. The stand-in's accepts, so the fixture's
    /// three-line TERMS pass; the real check runs in ProvisionTargetTermsCheckTest (commitRealTermsCheck).
    static final String CHECK_STUB = "class Refusal(Exception):\n    pass\n\n\ndef check_candidate(raw, where, host_root):\n    pass\n";
    static final String TERMS_STAND_IN = "#!/usr/bin/python3 -I\n# temper-terms, stand-in\n" + CHECK_STUB;
    static final String INSTALLED_CHECKER = "usr/local/lib/temper-v2/terms/temper-terms";
    static final Path REAL_TERMS_PROGRAM = Path.of("..", "temper-terms", "src", "main", "python", "temper-terms").toAbsolutePath().normalize();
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
                                                                       "apt-get", "install",
                                                                       "systemctl", "daemon-reload",
                                                                       "dpkg-query", "--show"));

    /// The two tools' fixture tarballs (#330): what each command prints for its version flag (a real Maven prints `Apache Maven X`, a real JDK `openjdk version "X"` on stderr), whether
    /// the Maven tarball carries `bin/mvn` at all, and the extra essential commands the definition lists.
    record Kit(String mvnBody, String javaBody, boolean mvnBin, String essential) {
        static final String MVN = "#!/bin/sh\necho 'Apache Maven 9.9.9 (fixture)'\n";
        static final String JAVA = "#!/bin/sh\necho 'openjdk version \"25.9.9\" 2026-01-01' >&2\n";
        static final Kit OK = new Kit(MVN, JAVA, true, "sed grep");

        Kit withMvn(String body) {
            return new Kit(body, javaBody, mvnBin, essential);
        }

        Kit withJava(String body) {
            return new Kit(mvnBody, body, mvnBin, essential);
        }

        Kit withoutMvnBin() {
            return new Kit(mvnBody, javaBody, false, essential);
        }

        Kit withEssential(String commands) {
            return new Kit(mvnBody, javaBody, mvnBin, commands);
        }
    }

    private final Kit kit;

    ProvisionFixture(Path work) throws IOException, InterruptedException {
        this(work, Kit.OK);
    }

    ProvisionFixture(Path work, Kit kit) throws IOException, InterruptedException {
        this.kit = kit;
        this.work = work;
        this.root = work.resolve("root");
        this.tools = work.resolve("tools");
        this.src = work.resolve("src");
        this.key = root.resolve("login.pub");
        this.trace = work.resolve("trace.log");
        Files.createDirectories(root.resolve("etc"));
        Files.createDirectories(root.resolve("usr/local/lib"));
        Files.createDirectories(root.resolve("etc/ssh"));
        Files.createDirectories(tools);
        Files.writeString(root.resolve("etc/passwd"), "root:x:0:0:root:/root:/bin/bash\n");
        Files.writeString(root.resolve("etc/shadow"), "root:*:19000:0:99999:7:::\n");
        Files.writeString(root.resolve("etc/group"), "root:x:0:\n");  // the real drift-read reads the group file
        Files.writeString(root.resolve(".fake-root"), "");  // and refuses a DRIFT_ROOT without the marker
        Files.writeString(root.resolve("etc/ssh/sshd_config"), "# stock\nInclude /etc/ssh/sshd_config.d/*.conf\nPermitRootLogin no\n");
        Files.writeString(key, KEY + "\n");
        Files.writeString(trace, "");
        writeSource();
        tighten();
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
        // the real ledger grammar: the provisioner folds the exceptions file into ledger field 3 with its rows_digest, read from this commit (C-SWITCH-R10c1)
        Files.copy(Path.of("..", "..", "ops", "v2", "gate", "lib", "ledger_form.py").toAbsolutePath().normalize(), gate.resolve("lib/ledger_form.py"));
        Files.writeString(gate.resolve("rows/host-gates.rows"),
                          "# rows <T> <A> <D>\nid: c1\nkind: read\nact: gate /usr/local/lib/temper-v2/gate/drift-read | target: uid <T> sha256:<D>\n");
        Files.createDirectories(src.resolve("ops/v2/lib"));
        Files.createDirectories(src.resolve("ops/v2/provision"));
        Files.copy(ROOT_IO, src.resolve("ops/v2/lib/root-io"));
        if (Files.exists(INSTALL_WRITES)) {  // the real table: S3 reads it from the commit (C-V276-R3 1); without it the provisioner refuses
            Files.copy(INSTALL_WRITES, src.resolve("ops/v2/lib/install-writes"));
        }
        Files.writeString(src.resolve("ops/v2/provision/temper-provision"), "#!/usr/bin/python3 -IS\n# the provisioner, stand-in\n");
        Files.createDirectories(src.resolve("ops/v2/provision/terms"));
        Files.writeString(src.resolve("ops/v2/provision/terms/" + HOST + ".toml"), TERMS);
        Files.writeString(src.resolve("ops/v2/provision/mirrors.txt"), "pragmaticalabs/pragmatica\npragmaticalabs/temper\n");
        Files.createDirectories(src.resolve("ops/v2/install"));
        Files.writeString(src.resolve("ops/v2/install/temper-update"), "#!/usr/bin/python3 -I\n# temper-update, stand-in\n");
        writeToolchain();
        writeSeedHost();
        Files.createDirectories(src.resolve("v2/temper-terms/src/main/python"));  // the tree `temper-install terms` installs under LIB/terms; the provisioner installs it before seed-host
        Files.writeString(src.resolve(TERMS_PROGRAM), TERMS_STAND_IN);

        for (var exe : List.of(gate.resolve("temper-gate"), gate.resolve("lib/drift-read"), gate.resolve("lib/controller-hosts"), src.resolve("ops/v2/lib/root-io"),
                               src.resolve("ops/v2/provision/temper-provision"), src.resolve(TERMS_PROGRAM), src.resolve("ops/v2/install/temper-update"))) {
            Files.setPosixFilePermissions(exe, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        Files.createDirectories(src.resolve("v2/ci"));
        Files.writeString(src.resolve("v2/ci/terra-pin"), TerraFixture.PIN + "\n");
        git("init", "-q", "-b", "main");
        // #288: no background git (maintenance, gc --auto) may run in the fixture repo: it creates and deletes files under .git while a test walks the tree.
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        git("add", ".");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "fixture");
    }

    static final String MAVEN = "apache-maven-9.9.9";
    static final String JDK = "zulu25.9.9-ca-jdk25.9.9-linux_x64";

    /// The commit's toolchain definition (#330): the real file's shape, the two tools at fixture names, each a tiny tarball (`bin/mvn`, `bin/java`, one relative link) whose digest the
    /// definition carries; the fake `curl` serves them from <work>/tarballs. Digest algorithms as in the real file: sha512 for maven, sha256 for java.
    private void writeToolchain() throws IOException, InterruptedException {
        try {
            var mvnEntry = kit.mvnBin() ? E.exec(MAVEN + "/bin/mvn", kit.mvnBody()) : E.file(MAVEN + "/README", "no bin/mvn in this tarball");
            var maven = TarFixture.tarGz(mvnEntry, E.file(MAVEN + "/lib/a.jar", "J"), E.link(MAVEN + "/lib/b.jar", "a.jar"));
            var jdk = TarFixture.tarGz(E.exec(JDK + "/bin/java", kit.javaBody()), E.file(JDK + "/legal/x", "L"), E.link(JDK + "/legal/y", "x"));

            Files.createDirectories(work.resolve("tarballs"));
            Files.write(work.resolve("tarballs/" + MAVEN + "-bin.tar.gz"), maven);
            Files.write(work.resolve("tarballs/" + JDK + ".tar.gz"), jdk);
            Files.writeString(src.resolve("ops/v2/provision/toolchain"), "# fixture toolchain\nroot /usr/local/lib/temper-tools\n"
                                                                         + "provisioned mvn java git\nessential " + kit.essential() + "\n"
                                                                         + "maven " + MAVEN + " https://example.invalid/" + MAVEN + "-bin.tar.gz " + TarFixture.digest("SHA-512", maven) + "\n"
                                                                         + "java " + JDK + " https://example.invalid/" + JDK + ".tar.gz " + TarFixture.digest("SHA-256", jdk) + "\n");
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    String tip() throws IOException, InterruptedException {
        return git("rev-parse", "HEAD").out().trim();
    }

    Out srcGit(String... args) throws IOException, InterruptedException {
        return git(args);
    }

    private Out git(String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of("git", "-C", src.toString()));

        command.addAll(List.of(args));

        var out = run(command, Map.of("PATH", "/usr/bin:/bin", "HOME", work.toString(), "GIT_CONFIG_NOSYSTEM", "1"));

        // root-io refuses a source with a group-writable directory, and a git object directory takes the host's umask (0002 on a build host).
        tightenDirectories(src);
        // a LIB move runs root-io checkout-state, which walks .git/HEAD, the refs and every ops/v2 file as trusted: a file the host umask made 0664 is refused like a directory
        stripGroupAndOtherWrite(src);

        return out;
    }

    private void writeSeedHost() throws IOException {
        var seed = src.resolve("ops/v2/provision/seed-host");

        // `seed.faithful` makes it do what rows:16 and rows:263 say seed-host does: rewrite the rows (<A>), take over temper.slice.
        // It records what temper.slice held when it started, so a test can tell WHO wrote the slice first. `seed.noop` exits 0 without
        // the ledger line; `seed.fail` fails after the partial write.
        Files.writeString(seed, """
                #!/bin/bash
                # argv (C-SH-PLAN 3, 5, 13, 15): apply --tip T --rev R [--through S] [--move] --root R --tools T --seam-anchor A --seam-uid U.
                # The environment carries no PROVISION_ROOT: the root is read from --root only.
                ARGV="$*"; ENV_ROOT="${PROVISION_ROOT-unset}"; VERB=$1; shift
                R=""; TIP=""; REV=""
                while [ $# -gt 0 ]; do
                  case $1 in --root) R=$2; shift;; --tip) TIP=$2; shift;; --rev) REV=$2; shift;; esac
                  shift
                done
                [ -n "$R" ] || { echo "seed-host: no --root" >&2; exit 2; }
                W="$(dirname "$R")"
                S="$R/etc/systemd/system/temper.slice"
                echo "seed-host $VERB" >> "$W/trace.log"
                echo "$ARGV" >> "$W/seed-argv.log"
                echo "PROVISION_ROOT=$ENV_ROOT" >> "$W/seed-env.log"
                if [ -e "$S" ]; then echo "seed-host sees temper.slice $(md5sum < "$S" | cut -d' ' -f1)" >> "$W/trace.log"; else echo "seed-host sees temper.slice absent" >> "$W/trace.log"; fi
                T="$R/usr/local/lib/temper-v2/terms/temper-terms"
                if [ -x "$T" ]; then echo "seed-host sees temper-terms $(md5sum < "$T" | cut -d' ' -f1)" >> "$W/trace.log"; else echo "seed-host sees temper-terms absent" >> "$W/trace.log"; fi
                [ -e "$W/seed.noop" ] && exit 0
                if [ -e "$W/seed.faithful" ]; then
                  sed -i 's/<A>/7777/g' "$R/etc/temper/host-gates.rows"
                  mkdir -p "$R/etc/systemd/system"
                  printf '[Unit]\\nDescription=temper party\\n\\n[Slice]\\nMemoryMax=seed\\nDelegate=yes\\n' > "$S"
                fi
                [ -e "$W/seed.fail" ] && { echo "seed-host: partial write" >&2; exit 1; }
                # the line describes the installed bytes (lane-sh-c's I7): `<utc> seed-host <md5 rows> <md5 terms> <rev> <tip>`
                RM=$(md5sum < "$R/etc/temper/host-gates.rows" | cut -d' ' -f1); TM=$(md5sum < "$R/etc/temper/terms" | cut -d' ' -f1)
                # I8, as the real seed-host (SeedHostPlanTest pins it): a rerun with the same argv whose last seed-host line still describes the installed rows
                # and terms changes nothing and appends no line ("DONE restarted only"); a stop after its append and before the provisioner's stage record is such a rerun
                LASTSEED=$(grep ' seed-host ' "$R/etc/temper/ledger" 2>/dev/null | tail -1 | cut -d' ' -f3,4)
                if [ -f "$W/seed.applied" ] && [ "$(cat "$W/seed.applied")" = "$ARGV" ] && [ "$LASTSEED" = "$RM $TM" ]; then echo "DONE restarted only: no ledger line"; exit 0; fi
                echo "2026-01-01T00:00:00Z seed-host $RM $TM $REV $TIP" >> "$R/etc/temper/ledger"
                printf '%s' "$ARGV" > "$W/seed.applied"
                """);
        Files.setPosixFilePermissions(seed, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    /// A new commit whose drift-read is `source` (tip() moves). S3's reader is loaded from the commit, never the working tree.
    void commitDriftRead(String source) throws IOException, InterruptedException {
        Files.writeString(src.resolve("ops/v2/gate/lib/drift-read"), source);
        git("add", ".");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "drift-read");
    }

    /// The commit carries the REAL gate/lib/drift-read (C-V276-R1 4): S3 then runs the production reader through the provisioner, python3 -IS - s3 on stdin.
    void commitRealDriftRead() throws IOException, InterruptedException {
        commitDriftRead(Files.readString(Path.of("..", "..", "ops", "v2", "gate", "lib", "drift-read").toAbsolutePath().normalize()));
    }

    /// `name` holds a sudo rule `(ALL : ALL) ALL` as the real `sudo -l -U name` prints it; the account is added to the passwd file (uid `uid`).
    void sudoer(String name, int uid) throws IOException {
        appendPasswd(name + ":x:" + uid + ":" + uid + "::/home/" + name + ":/bin/bash");
        Files.writeString(work.resolve("sudo." + name), "Matching Defaults entries for " + name + " on fixture:\n    env_reset\n\nUser " + name
                                                      + " may run the following commands on fixture:\n    (ALL : ALL) ALL\n");
    }

    /// The commit no longer holds provision/seed-host (a new commit; tip() moves).
    void removeSeedHost() throws IOException, InterruptedException {
        git("rm", "-q", "ops/v2/provision/seed-host");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "no seed-host");
    }

    /// #501 F1: a new commit (tip() moves) whose temper-terms is `program` and whose terms blob for HOST is `terms`.
    void commitTermsProgram(String program, String terms) throws IOException, InterruptedException {
        Files.writeString(src.resolve(TERMS_PROGRAM), program);
        Files.setPosixFilePermissions(src.resolve(TERMS_PROGRAM), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(src.resolve("ops/v2/provision/terms/" + HOST + ".toml"), terms);
        git("add", ".");
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "terms program and blob");
    }

    /// #501 F1: the commit carries the REAL temper-terms and `terms` as the host's blob, so the provisioner's pre-write check is the production one.
    void commitRealTermsCheck(String terms) throws IOException, InterruptedException {
        commitTermsProgram(Files.readString(REAL_TERMS_PROGRAM), terms);
    }

    /// #501 (CTO 12-21): the REAL temper-terms installed on the host (LIB/terms, the last provisioned commit's): the checker for a target commit whose own
    /// temper-terms predates check_candidate, read through root-io.
    void installCurrentChecker() throws IOException {
        installChecker(Files.readString(REAL_TERMS_PROGRAM));
    }

    /// the host's installed temper-terms (LIB/terms) with these bytes: an older one predates check_candidate
    void installChecker(String program) throws IOException {
        plant(INSTALLED_CHECKER, program);
    }

    /// #501 (CTO 12-21 amendment): the REAL temper-terms beside the copied provisioner, as in a checkout (work/v2/temper-terms/...), NOT on the host: the
    /// provisioner must not read it (only root-io's read of the host LIB counts).
    void placeCheckerBesideTheProvisioner() throws IOException {
        var dir = Files.createDirectories(work.resolve(TERMS_PROGRAM).getParent());
        var program = dir.resolve("temper-terms");

        Files.copy(REAL_TERMS_PROGRAM, program, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        for (var d = dir; !d.equals(work); d = d.getParent()) {
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    /// the host's live /proc/meminfo, as the provisioner's target-terms check reads it (a fake root holds its own)
    void writeMeminfo(long memtotalBytes) throws IOException {
        plant("proc/meminfo", "MemTotal:       " + memtotalBytes / 1024 + " kB\nMemFree:        1048576 kB\nKReclaimable:    1024 kB\n");
    }

    /// The commit no longer holds the temper-terms tree (a new commit; tip() moves).
    void removeTermsTree() throws IOException, InterruptedException {
        git("rm", "-q", TERMS_PROGRAM);
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "-m", "no terms tree");
    }

    void writeTools() throws IOException {
        var realGit = Stream.of("/usr/bin/git", "/bin/git", "/usr/local/bin/git").filter(p -> Files.isExecutable(Path.of(p))).findFirst().orElse("/usr/bin/git");

        tool("git", """
                if [ "$1" = clone ] && [ "$2" = --mirror ]; then
                  echo "git clone $2 $3 $4" >> "$TRACE"
                  [ -e "$WORK/clone.fail" ] && { echo "fatal: unable to access" >&2; exit 128; }
                  exec %s init -q --bare "$4"
                fi
                exec %s "$@"
                """.formatted(realGit, realGit));
        // runs the rest as itself: the test cannot change uid. What it records is the drop, and the environment the dropped command gets.
        tool("setpriv", """
                echo "setpriv $*" >> "$WORK/drops.log"
                echo "setpriv-env HOME=$HOME GIT_CONFIG_NOSYSTEM=$GIT_CONFIG_NOSYSTEM GIT_TERMINAL_PROMPT=$GIT_TERMINAL_PROMPT LC_ALL=$LC_ALL" >> "$WORK/drops.log"
                [ "$1" = --reuid=temper ] && [ "$2" = --regid=temper ] && [ "$3" = --init-groups ] || { echo "setpriv: bad drop" >&2; exit 1; }
                shift 3
                exec "$@"
                """);
        // S3's reader runs under it: the real interpreter, so the committed drift-read source is what executes
        tool("python3", "env | grep '^DRIFT_' | sed 's/=.*//' | sort > \"$WORK/s3-env.log\"\nexec %s \"$@\"\n".formatted(Stream.of("/usr/bin/python3", "/bin/python3", "/usr/local/bin/python3").filter(p -> Files.isExecutable(Path.of(p))).findFirst().orElse("/usr/bin/python3")));
        // the real drift-read's sudo read (`sudo -l -U NAME`): a rule file `sudo.NAME` in the work directory is the answer, none is "not allowed" (rc 1)
        tool("sudo", """
                [ "$1" = -l ] && [ "$2" = -U ] || { echo "sudo: bad call $*" >&2; exit 2; }
                echo "sudo $* PATH=$PATH" >> "$WORK/sudo-calls.log"
                if [ -e "$WORK/sudo.$3" ]; then command -p cat "$WORK/sudo.$3"; exit 0; fi  # the reader runs tools with PATH = the tool dir alone
                echo "User $3 is not allowed to run sudo on fixture." ; exit 1
                """);
        // the toolchain step's download: the tarball named like the URL's last segment, from <work>/tarballs; `curl.fail` makes it fail like a dead network
        tool("curl", """
                echo "curl ${!#}" >> "$TRACE"
                [ -e "$WORK/curl.fail" ] && { echo "curl: (6) Could not resolve host" >&2; exit 6; }
                exec /bin/cat "$WORK/tarballs/$(basename "${!#}")"
                """);
        tool("test", "exec /usr/bin/test \"$@\"\n");
        // `find /var/spool/cron -mindepth 2 -maxdepth 2 -path /var/spool/cron/crontabs/* -type f -printf '%u\t%f\0'`: the owner is the file's name unless
        // `find.owner.<name>` says another (a file whose owner is not the user it names). The directory itself is listed through the fake root.
        tool("find", """
                set -o pipefail
                [ "$1" = /var/spool/cron ] || { echo "find: unexpected path $1" >&2; exit 2; }
                [ "$*" = "/var/spool/cron -mindepth 2 -maxdepth 2 -path /var/spool/cron/crontabs/* -type f -printf %u\\t%f\\0" ] || { echo "find: unexpected arguments $*" >&2; exit 2; }
                d="$PROVISION_ROOT/var/spool/cron"
                /usr/bin/find "$d" -mindepth 2 -maxdepth 2 -path "$d/crontabs/*" -type f -printf '%f\\0' | while IFS= read -r -d '' n; do
                  owner=$n; [ -e "$WORK/find.owner.$n" ] && owner=$(cat "$WORK/find.owner.$n")
                  printf '%s\\t%s\\0' "$owner" "$n"
                done
                """);
        tool("mv", "exec /bin/mv \"$@\"\n");
        tool("mkdir", "exec /bin/mkdir \"$@\"\n");
        // -T answers per user: temper's AuthorizedKeysFile; any other user's `permitrootlogin` (the drop-in leaks into it when `sshd.leak` names that user)
        tool("sshd", """
                case $1 in
                  -t) echo "sshd -t" >> "$TRACE"; [ -e "$WORK/sshd.reject" ] && { echo "sshd: bad config" >&2; exit 255; }; exit 0;;
                  -T) echo "sshd $*" >> "$TRACE"
                      # `sshd.stick`: once the drop-in exists, a group-writable bit lands on it, so root-io's `remove` REFUSES to take it back out
                      if [ -e "$WORK/sshd.stick" ]; then chmod g+w "$PROVISION_ROOT/etc/ssh/sshd_config.d/90-temper-login.conf" 2>/dev/null; fi
                      user=${3#user=}; user=${user%%,*}
                      if [ "$user" = temper ]; then
                        # the key path the drop-in leaves in force: `sshd.say` prints the file's lines verbatim (some other string than temper's), `sshd.upperU` / `sshd.pctpct` /
                        # `sshd.stock` are OpenSSH 9.6's unexpanded tokens (r1, 03-provision-F4-sshd.txt), `sshd.nomatch` the wrong path ONLY (md-P20)
                        if [ -e "$WORK/sshd.say" ]; then cat "$WORK/sshd.say"
                        elif [ -e "$WORK/sshd.upperU" ]; then echo "authorizedkeysfile /etc/ssh/authorized_keys/%U"
                        elif [ -e "$WORK/sshd.pctpct" ]; then echo "authorizedkeysfile /etc/ssh/authorized_keys/%%u"
                        elif [ -e "$WORK/sshd.stock" ]; then echo "authorizedkeysfile /etc/ssh/authorized_keys/%u"; echo "authorizedkeysfile .ssh/authorized_keys .ssh/authorized_keys2"
                        elif [ -e "$WORK/sshd.nomatch" ]; then echo "authorizedkeysfile .ssh/authorized_keys"
                        else echo "authorizedkeysfile /etc/ssh/authorized_keys/temper"; fi
                        # the effective values the drop-in must leave in force; `sshd.override` (lines `key value`) plants an earlier `Match all` that wins over them.
                        for kv in "allowtcpforwarding remote" "allowstreamlocalforwarding no" "clientaliveinterval 15" "clientalivecountmax 3" "permittunnel no" "permituserrc no"; do
                          k=${kv%% *}; v=${kv#* }
                          if [ -e "$WORK/sshd.override" ]; then while read -r ok ov; do [ "$ok" = "$k" ] && v=$ov; done < "$WORK/sshd.override"; fi
                          echo "$k $v"
                        done
                        exit 0
                      fi
                      if [ -e "$PROVISION_ROOT/etc/ssh/sshd_config.d/90-temper-login.conf" ] && [ -e "$WORK/sshd.leak" ] && [ "$user" = "$(cat "$WORK/sshd.leak")" ]; then
                        echo "permitrootlogin yes"
                      else
                        echo "permitrootlogin no"
                      fi
                      exit 0;;
                  *) echo "sshd: bad flag $1" >&2; exit 2;;
                esac
                """);
        tool("getent", """
                db=$1; name=$2
                echo "getent $*" >> "$WORK/getent-calls.log"
                case $db in passwd|shadow|group) ;; *) exit 1;; esac
                [ "$db" = passwd ] && [ -e "$WORK/getent.garble" ] && [ "$name" = "$(command -p cat "$WORK/getent.garble")" ] && { echo "$name:x"; exit 0; }
                [ "$db" = passwd ] && [ -e "$WORK/getent.fail" ] && [ "$name" = "$(command -p cat "$WORK/getent.fail")" ] && { echo "getent: backend unreachable" >&2; exit 3; }
                line=$(command -p grep "^$name:" "$PROVISION_ROOT/etc/$db" 2>/dev/null | command -p head -1)  # the reader runs tools with PATH = the tool dir alone
                [ -n "$line" ] || exit 2
                echo "$line"
                """);
        // faithful to dpkg-query's option parser: `-f=X` is option -f with the VALUE `=X`, so the status prints as `=ii ` (L1 F8); a package
        // dpkg has never seen is an error on stderr and rc 1, with nothing on stdout for it.
        tool("dpkg-query", helpCase("dpkg-query") + """
                [ -e "$WORK/dpkg.broken" ] && { echo "dpkg-query: error: cannot read the status area" >&2; exit 2; }
                fmt=; pk=(); rc=0
                while [ $# -gt 0 ]; do
                  case $1 in
                    --show) shift;;
                    -f) fmt=$2; shift 2;;
                    -f*) fmt=${1#-f}; shift;;
                    --showformat=*) fmt=${1#*=}; shift;;
                    *) pk+=("$1"); shift;;
                  esac
                done
                # the real dpkg-query answers in package-name order, never in argument order (c14, C-SWITCH-R9); the fault files plant what a
                # wrong tool could print: dpkg.drop (a queried name left out, rc 0), dpkg.dup (a name printed twice), dpkg.extra (a name nobody asked for)
                [ -e "$WORK/dpkg.extra" ] && pk+=("$(command -p cat "$WORK/dpkg.extra")")
                [ -e "$WORK/dpkg.dup" ] && pk+=("$(command -p cat "$WORK/dpkg.dup")")
                sorted=$(printf '%s\\n' "${pk[@]}" | LC_ALL=C command -p sort)
                while IFS= read -r p; do
                  [ -n "$p" ] || continue
                  [ -e "$WORK/dpkg.drop" ] && [ "$p" = "$(command -p cat "$WORK/dpkg.drop")" ] && continue
                  line=$(grep -E "^$p(=|$)" "$PROVISION_ROOT/var/lib/fake-dpkg" 2>/dev/null | head -1)
                  if [ -n "$line" ]; then
                    ver=${line#*=}; [ "$ver" = "$line" ] && ver=1.0
                    out=${fmt//'${db:Status-Abbrev}'/ii }; out=${out//'${Version}'/$ver}; out=${out//'${Package}'/$p}
                    printf '%b' "$out"
                  else
                    echo "dpkg-query: no packages found matching $p" >&2; rc=1
                  fi
                done <<< "$sorted"
                exit $rc
                """);
        tool("apt-get", helpCase("apt-get") + """
                echo "apt-get $*" >> "$TRACE"
                [ "$1" = install ] || exit 1
                shift
                mkdir -p "$PROVISION_ROOT/var/lib"
                for p in "$@"; do case $p in -*) ;; *) echo "$p" >> "$PROVISION_ROOT/var/lib/fake-dpkg";; esac; done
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
                all="$*"; name=${@: -1}; su=; sg=
                while [ $# -gt 1 ]; do
                  case $1 in
                    --add-subuids) su=$2; shift 2;;
                    --add-subgids) sg=$2; shift 2;;
                    *) echo "usermod: bad flag $1" >&2; exit 2;;
                  esac
                done
                grep -q "^$name:" "$PROVISION_ROOT/etc/passwd" || { echo "no user" >&2; exit 6; }
                [ -n "$su" ] && echo "$name:${su%-*}:$(( ${su#*-} - ${su%-*} + 1 ))" >> "$PROVISION_ROOT/etc/subuid"
                [ -n "$sg" ] && echo "$name:${sg%-*}:$(( ${sg#*-} - ${sg%-*} + 1 ))" >> "$PROVISION_ROOT/etc/subgid"
                echo "usermod $all" >> "$TRACE"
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
                if [ $# -ge 3 ]; then echo "visudo copy $fin $f" >> "$TRACE"; else echo "visudo whole $fin" >> "$TRACE"; [ -e "$WORK/visudo.rejectwhole" ] && exit 1; { [ -e "$WORK/visudo.rejectwholeupdate" ] && [ -e "$PROVISION_ROOT/etc/sudoers.d/temper-update" ]; } && exit 1; exit 0; fi
                case "$f" in */temper-update) [ -e "$WORK/visudo.rejectupdate" ] && exit 1;; esac
                [ -e "$WORK/visudo.reject" ] && exit 1
                [ -f "$f" ] || exit 1
                grep -q aether "$f" && exit 1
                exit 0
                """);
        tool("systemctl", helpCase("systemctl") + """
                echo "systemctl $*" >> "$TRACE"
                case "$*" in
                  *is-active*) [ -e "$WORK/agent.active" ] && exit 0; exit 4;;
                  *list-units*) [ -e "$WORK/jobs.loaded" ] && command -p cat "$WORK/jobs.loaded"; exit 0;;
                esac
                exit 0
                """);
    }

    private String helpCase(String tool) {
        return "case $1 in --help) cat <<'HELP_EOF'\n" + helpFlags.get(tool) + "\nHELP_EOF\nexit 0;; esac\n";
    }

    /// `<tool> --help` prints exactly `text` (a stock host's real output, quoted in the test that uses it).
    ProvisionFixture helpText(String tool, String text) throws IOException {
        helpFlags.put(tool, text);
        writeTools();  // the fakes are written once by fresh(): without this the text never reaches the tool

        return this;
    }

    private void tool(String name, String body) throws IOException {
        var p = tools.resolve(name);

        Files.writeString(p, "#!/bin/bash\nWORK=\"$(cd \"$(command -p dirname \"$0\")/..\" && pwd)\"; PROVISION_ROOT=\"$WORK/root\"; TRACE=\"$WORK/trace.log\"\n" + body);
        Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    void plant(String relative, String content) throws IOException {
        var p = root.resolve(relative);

        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
        tighten();
    }

    /// Every directory under the root 0755, so a test's own `chmod` is the only thing that makes a component writable by others
    /// (the JVM's umask is not ours to know).
    void tighten() throws IOException {
        tightenDirectories(root);
        tightenDirectories(src);
        stripGroupAndOtherWrite(root);
    }

    /// A file the host's umask made 0664 is a refusal for root-io's walk (every component, the leaf included, must not be group/other-writable).
    private static void stripGroupAndOtherWrite(Path top) throws IOException {
        try (var s = Files.walk(top)) {
            for (var p : (Iterable<Path>) s::iterator) {
                if (Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS) && Files.isReadable(p)) {
                    var perms = Files.getPosixFilePermissions(p);

                    perms.remove(java.nio.file.attribute.PosixFilePermission.GROUP_WRITE);
                    perms.remove(java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE);
                    Files.setPosixFilePermissions(p, perms);
                }
            }
        }
    }

    private static void tightenDirectories(Path top) throws IOException {
        try (var s = Files.walk(top)) {
            for (var p : (Iterable<Path>) s::iterator) {
                if (Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS) && Files.isReadable(p)) {
                    Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
                }
            }
        }
    }

    void chmod(String relative, String perms) throws IOException {
        Files.setPosixFilePermissions(root.resolve(relative), PosixFilePermissions.fromString(perms));
    }

    /// `relative` becomes a symlink to `target` (an absolute path inside the fake root, or a relative one).
    void symlink(String relative, Path target) throws IOException {
        var p = root.resolve(relative);

        if (Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            deleteTree(p);
        } else {
            Files.deleteIfExists(p);
        }

        Files.createDirectories(p.getParent());
        Files.createSymbolicLink(p, target);
    }

    /// Replaces the directory `relative` by a symlink to a copy of it (`<relative>.real`): every read through the link sees the same bytes.
    void moveAndLink(String relative) throws IOException, InterruptedException {
        var p = root.resolve(relative);
        var real = root.resolve(relative + ".real");

        Files.move(p, real);
        Files.createSymbolicLink(p, real);
    }

    /// The file `relative` can no longer be read: mode 000, or, for a caller that can read anything (root), a directory in its place.
    /// Returns false when the read could not be made to fail (a directory standing in a directory's place under root).
    boolean unreadable(String relative) throws IOException {
        var p = root.resolve(relative);

        Files.createDirectories(p.getParent());

        if (!Files.exists(p)) {
            Files.writeString(p, "x\n");
        }

        Files.setPosixFilePermissions(p, java.util.Set.of());

        if (Files.isReadable(p)) {
            if (Files.isDirectory(p)) {
                return false;
            }

            Files.delete(p);
            Files.createDirectory(p);
        }

        return true;
    }

    /// Gives every entry its mode back so the temp directory can be deleted (a directory is opened before it is listed).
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
        } else {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    static void deleteTree(Path dir) throws IOException {
        try (var s = Files.walk(dir)) {
            for (var p : (Iterable<Path>) s.sorted(java.util.Comparator.reverseOrder())::iterator) {
                Files.delete(p);
            }
        }
    }

    void flagWith(String name, String content) throws IOException {
        Files.writeString(work.resolve(name), content);
    }

    void appendPasswd(String line) throws IOException {
        Files.writeString(root.resolve("etc/passwd"), line + "\n", java.nio.file.StandardOpenOption.APPEND);
    }

    void appendShadow(String line) throws IOException {
        Files.writeString(root.resolve("etc/shadow"), line + "\n", java.nio.file.StandardOpenOption.APPEND);
    }

    void flag(String name) throws IOException {
        Files.writeString(work.resolve(name), "");
    }

    void unflag(String name) throws IOException {
        Files.deleteIfExists(work.resolve(name));
    }

    /// What the fake setpriv saw: every dropped command and its environment (a separate file, so read-only probes do not move the trace).
    String dropsText() throws IOException {
        var p = work.resolve("drops.log");

        return Files.exists(p) ? Files.readString(p) : "";
    }

    String traceText() throws IOException {
        return Files.readString(trace);
    }

    /// Every file, directory and link under the root with its type, mode and bytes: two equal snapshots are a byte-identical root.
    /// An entry that cannot be read is recorded as such (a planted mode-000 file must not break the instrument).
    Map<String, String> snapshot() throws IOException {
        var m = new TreeMap<String, String>();

        Files.walkFileTree(root, new java.nio.file.SimpleFileVisitor<>() {
            @Override
            public java.nio.file.FileVisitResult preVisitDirectory(Path d, java.nio.file.attribute.BasicFileAttributes a) throws IOException {
                m.put(root.relativize(d).toString(), "dir " + PosixFilePermissions.toString(Files.getPosixFilePermissions(d)));

                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFile(Path p, java.nio.file.attribute.BasicFileAttributes a) throws IOException {
                var rel = root.relativize(p).toString();

                if (a.isSymbolicLink()) {
                    m.put(rel, "link " + Files.readSymbolicLink(p));
                } else if (Files.isReadable(p)) {
                    m.put(rel, "file " + PosixFilePermissions.toString(Files.getPosixFilePermissions(p)) + " " + Files.readString(p));
                } else {
                    m.put(rel, "unreadable " + PosixFilePermissions.toString(Files.getPosixFilePermissions(p)));
                }

                return java.nio.file.FileVisitResult.CONTINUE;
            }

            @Override
            public java.nio.file.FileVisitResult visitFileFailed(Path p, IOException e) {
                m.put(root.relativize(p).toString(), "unreadable");

                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });

        return m;
    }

    /// Every regular file under the root whose bytes contain `marker`.
    java.util.List<String> filesHolding(String marker) throws IOException {
        var found = new ArrayList<String>();

        Files.walkFileTree(root, new java.nio.file.SimpleFileVisitor<>() {
            @Override
            public java.nio.file.FileVisitResult visitFile(Path p, java.nio.file.attribute.BasicFileAttributes a) throws IOException {
                if (a.isRegularFile() && Files.isReadable(p) && new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1).contains(marker)) {
                    found.add(root.relativize(p).toString());
                }

                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });

        return found;
    }

    /// Installs `script` (the real one, or a mutant of it) as <work>/ops/v2/provision/temper-provision and the real root-io as
    /// <work>/ops/v2/lib/root-io, both 0755: the layout the script derives root-io's path from, and the seam anchor.
    Path install(Path script) throws IOException {
        var installed = installPlain(script);

        if (tamperTerms || tamperRows || hooked) {
            wrapRootIo();
        }

        return installed;
    }

    boolean tamperTerms;
    boolean tamperRows;
    boolean hooked;

    /// Test hook (LIB move): while on, root-io is told to send itself SIGTERM after its 3rd host change whenever it installs into LIB.prev, so the build beside LIB stops
    /// half-way. Taken per run (the flag file `beside.kill` in the work directory), so a test can stop one run and let the next pass.
    void killBuildBesideLib(boolean on) throws IOException {
        hooked = true;

        var flag = work.resolve("beside.kill");

        if (on) {
            Files.writeString(flag, "");
        } else {
            Files.deleteIfExists(flag);
        }
    }
    String sudoUser = "owner";

    /// Test hook: like [#tamperTermsAfterWrite], for the rows (a host-side change between the etc write and the ledger step).
    void tamperRowsAfterWrite() {
        tamperRows = true;
    }

    /// Test hook: root-io is wrapped so that, while the flag file `ledger.fail` exists in the work directory, `ledger-append` fails (rc 13) and writes nothing:
    /// the disk-full or killed-before-the-append case. Taken per run, so a test can fail one run and let the next pass. The file may hold a number k: the first k
    /// appends (counted in `ledger.seen` while the flag exists) pass, so a fresh run's bootstrap line (CTO pick (a)) can pass and the ledger step's fail.
    void failLedgerAppendWhileFlagged() {
        hooked = true;
    }

    /// Test hook (CTO pick (a), a stop at each write of a run): root-io is wrapped so that the `n`th call of a writing verb (counted over the run, 1-based) fails
    /// (rc 13) before it runs, so the host is left exactly as a stop between two writes leaves it; `stop.where` names the verb and its last argument. The hook is
    /// taken off by [#noStop], so the next run is the resume.
    void stopBeforeWrite(int n) throws IOException {
        hooked = true;
        Files.writeString(work.resolve("stop.at"), Integer.toString(n));
        Files.deleteIfExists(work.resolve("stop.seen"));
        Files.deleteIfExists(work.resolve("stop.where"));
    }

    void noStop() throws IOException {
        Files.deleteIfExists(work.resolve("stop.at"));
    }

    /// The verb and last argument the [#stopBeforeWrite] hook stopped before, or null when the run made fewer writes.
    String stoppedBefore() throws IOException {
        var where = work.resolve("stop.where");

        return Files.exists(where) ? Files.readString(where).strip() : null;
    }

    /// The owner's login user as the provisioner sees it: the SUDO_USER of its environment ("owner" unless a test says otherwise; null = unset).
    void ownerLoginUser(String name) {
        sudoUser = name;
    }

    /// Test hook: root-io is replaced by a wrapper that runs the real one and then appends a byte to the terms file when the call was a `write` of it,
    /// so the readback the provisioner makes afterwards sees bytes that are not the commit blob (a host-side tamper between write and read).
    void tamperTermsAfterWrite() {
        tamperTerms = true;
    }

    private void wrapRootIo() throws IOException {
        var rootIo = work.resolve("ops/v2/lib/root-io");
        var real = work.resolve("ops/v2/lib/root-io.real");

        Files.move(rootIo, real, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(rootIo, """
                #!/bin/bash
                W="$(dirname "$0")/../../.."
                for a in "$@"; do
                  if [ "$a" = ledger-append ] && [ -e "$W/ledger.fail" ]; then
                    n=$(( $(cat "$W/ledger.seen" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$W/ledger.seen"
                    k=$(cat "$W/ledger.fail"); [ "$n" -gt "${k:-0}" ] && { echo "FAIL: ledger-append: no space left (test hook)" >&2; exit 13; }
                  fi
                done
                if [ -e "$W/stop.at" ]; then
                  for a in "$@"; do
                    case "$a" in
                      write|mkdir|install-from-commit|exchange|ledger-append|remove|symlink|install-archive|host-exec)
                        n=$(( $(cat "$W/stop.seen" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$W/stop.seen"
                        if [ "$n" = "$(cat "$W/stop.at")" ]; then echo "$a ${!#}" > "$W/stop.where"; echo "FAIL: stopped before $a ${!#} (test hook)" >&2; exit 13; fi
                        break;;
                      canon|read|show-from-commit|host-read|is-ancestor|checkout-state) break;;
                    esac
                  done
                fi
                ic=0; beside=0
                for a in "$@"; do
                  [ "$a" = install-from-commit ] && ic=1
                  case "$a" in */temper-v2.prev) beside=1;; esac
                done
                if [ "$ic" = 1 ] && [ "$beside" = 1 ] && [ -e "$(dirname "$0")/../../../beside.kill" ]; then exec "$(dirname "$0")/root-io.real" --seam-term-after 3 "$@"; fi
                "$(dirname "$0")/root-io.real" "$@"
                rc=$?
                prev=""; root=/; write=0
                for a in "$@"; do
                  [ "$prev" = "--root" ] && root="$a"
                  [ "$a" = "write" ] && write=1
                  prev="$a"
                done
                if [ "%s" = true ] && [ "$write" = 1 ] && [ "$rc" = 0 ] && [ "${prev##*/}" = "terms" ]; then printf 'X' >> "$root/etc/temper/terms"; fi
                if [ "%s" = true ] && [ "$write" = 1 ] && [ "$rc" = 0 ] && [ "${prev##*/}" = "host-gates.rows" ]; then printf 'X' >> "$root/etc/temper/host-gates.rows"; fi
                exit $rc
                """.formatted(tamperTerms, tamperRows));
        Files.setPosixFilePermissions(rootIo, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    private Path installPlain(Path script) throws IOException {
        var provisionDir = Files.createDirectories(work.resolve("ops/v2/provision"));
        var libDir = Files.createDirectories(work.resolve("ops/v2/lib"));
        var installed = provisionDir.resolve("temper-provision");

        Files.copy(script, installed, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.copy(ROOT_IO, libDir.resolve("root-io"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        for (var p : List.of(installed, libDir.resolve("root-io"))) {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        for (var d : List.of(work.resolve("ops"), work.resolve("ops/v2"), provisionDir, libDir, tools)) {
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        Files.setPosixFilePermissions(work, PosixFilePermissions.fromString("rwxr-xr-x"));

        return installed;
    }

    static String uid() throws IOException, InterruptedException {
        return run(List.of("id", "-u"), Map.of()).out().trim();
    }

    /// The seam options every run carries: the layout's anchor and the uid that counts as root.
    List<String> seam() throws IOException, InterruptedException {
        return List.of("--seam-anchor", work.toString(), "--seam-uid", uid());
    }

    /// v310: the first LIB move (the bootstrap) passes the same ci-ok gate as every later move, so every run carries a local ci-ok that REPLAYS the real capture
    /// (src/test/resources/ci-ok/success.json, the ci-ok of 5032c7932) with the asked tip's sha in place of the captured one. One server per test JVM. A test that points
    /// --ci-api at its own server passes it in `extra`, after this one: the later flag wins.
    private static final String CAPTURE_SHA = "5032c79324538168ea2e67a8581c1f253656390c";
    private static HttpServer ciOk;

    static synchronized String ciOkBase() throws IOException {
        if (ciOk == null) {
            var capture = Files.readString(Path.of("src", "test", "resources", "ci-ok", "success.json"));
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);

            server.createContext("/", ex -> {
                var m = Pattern.compile("/commits/([0-9a-f]{40})/check-runs").matcher(ex.getRequestURI().toString());
                var bytes = capture.replace(CAPTURE_SHA, m.find() ? m.group(1) : "").getBytes(StandardCharsets.UTF_8);

                ex.sendResponseHeaders(200, bytes.length);
                ex.getResponseBody().write(bytes);
                ex.close();
            });
            server.start();
            ciOk = server;
        }
        return "http://127.0.0.1:" + ciOk.getAddress().getPort();
    }

    Out provision(Path script, String... extra) throws IOException, InterruptedException {
        return provisionWithTip(script, tip(), extra);
    }

    Out provisionWithTip(Path script, String tip, String... extra) throws IOException, InterruptedException {
        return provisionAs(script, HOST, tip, extra);
    }

    Out provisionAs(Path script, String host, String tip, String... extra) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(script).toString(), "--src", src.toString(), "--digest", DIGEST, "--login-key",
                                                    KEY_ARG, "--host", host, "--tip", tip, "--root", root.toString(), "--tools", tools.toString()));

        command.addAll(seam());
        command.addAll(List.of("--ci-api", ciOkBase()));
        command.addAll(List.of(extra));

        return run(command, sudoUser == null ? Map.of() : Map.of("SUDO_USER", sudoUser));
    }

    Out raw(Path script, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>(List.of(install(script).toString()));

        command.addAll(List.of(args));

        return run(command, Map.of());
    }

    Out dry(Path script) throws IOException, InterruptedException {
        return provision(script);
    }

    Out live(Path script) throws IOException, InterruptedException {
        return provision(script, "--live");
    }

    /// A test class that runs concurrently (ProvisionMutantTest, ProvisionLibMoveTest) writes an executable (the installed script, a fake tool) and then starts it while
    /// another thread is starting a child: that child holds every inherited descriptor, the write one included, until its spawn helper closes them, and an exec of the file
    /// in that window fails with ETXTBSY ("error=26, Text file busy"). Only that start failure is retried; the child never ran, so nothing the test checks has happened yet.
    private static Process start(ProcessBuilder builder) throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                return builder.start();
            } catch (IOException e) {
                if (attempt == 10 || e.getMessage() == null || !e.getMessage().contains("error=26,")) {
                    throw e;
                }

                Thread.sleep(20L * attempt);
            }
        }
    }

    static Out run(List<String> command, Map<String, String> env) throws IOException, InterruptedException {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var out = Files.createTempFile("provision-out", ".txt");

        builder.environment().putAll(env);
        builder.redirectErrorStream(true);
        builder.redirectOutput(out.toFile());

        var process = start(builder);

        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly();

            throw new AssertionError("timed out: " + command);
        }

        var text = Files.readString(out);

        Files.delete(out);

        return new Out(process.exitValue(), text);
    }
}

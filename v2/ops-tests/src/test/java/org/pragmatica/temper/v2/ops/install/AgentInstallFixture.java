package org.pragmatica.temper.v2.ops.install;

import org.pragmatica.temper.v2.ops.HermeticProcess;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/// One fake agent host for `ops/v2/install/agent-install` (INSTALL A2): a copy of the script under `lib/install/` beside `lib/agent/temper-agent.service`
/// (the installer finds the unit by its own location), an empty `home` (the uid-temper home), an `etc` (the `/etc/temper` seam), and fake `systemctl`,
/// `stat` and `id` on PATH. The fakes log or answer from files in `fake/`; nothing runs as root and nothing touches a real unit manager.
final class AgentInstallFixture {
    static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    static final Path SCRIPT = OPS.resolve("install").resolve("agent-install");
    static final Path UNIT = OPS.resolve("agent").resolve("temper-agent.service");
    static final Path REPO = OPS.resolve("..").resolve("..").normalize();
    static final Path TERMS_SCRIPT = REPO.resolve("v2/temper-terms/src/main/python/temper-terms");
    static final Path TERMS_FIXTURE = REPO.resolve("v2/temper-agent/src/test/resources/terms-fixture.toml");
    static final String TIP = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678";
    static final String TIP2 = "0123456789abcdef0123456789abcdef01234567";
    /// The stub temper-terms' figures: distinct, so a file that holds one of them can only have got it from the program.
    static final String STUB_MAX = "424242421";
    static final String STUB_XMX = "313131313";
    static final String STUB_GIT_MAX = "515151515";
    static final String STUB_NON_HEAP = "100000000";
    static final String CANARY = "TEMPER_AGENT_KEY=CANARY-9f3a7c1e-do-not-read";

    record Outcome(int rc, String out, String err) {}

    private final Path dir;

    AgentInstallFixture(Path dir) throws Exception {
        this.dir = dir;
        Files.createDirectories(dir.resolve("lib/install"));
        Files.createDirectories(dir.resolve("lib/agent"));
        Files.createDirectories(home());
        Files.createDirectories(etc());
        Files.createDirectories(dir.resolve("fake"));
        Files.createDirectories(dir.resolve("xdg"));
        Files.createDirectories(dir.resolve("bin"));
        Files.createDirectories(dir.resolve("incoming"));
        copy(SCRIPT, dir.resolve("lib/install/agent-install"), true);
        copy(UNIT, dir.resolve("lib/agent/temper-agent.service"), false);
        write(dir.resolve("lib/install/temper-keys"), "#!/bin/sh\necho \"$*\" >> \"$FAKE_DIR/keys.log\"\n[ -f \"$FAKE_DIR/keys-rc\" ] && { echo 'temper-keys: keys.gen says switching' >&2; exit \"$(cat \"$FAKE_DIR/keys-rc\")\"; }\nexit 0\n", true);
        write(dir.resolve("bin/systemctl"), FAKE_SYSTEMCTL, true);
        write(dir.resolve("bin/stat"), "#!/bin/sh\ncase \"$*\" in *agent.env) cat \"$FAKE_DIR/stat-answer\";; *) exec /usr/bin/stat \"$@\";; esac\n", true);
        write(dir.resolve("bin/id"), "#!/bin/sh\ncase \"$*\" in -u) echo \"${FAKE_UID:-1000}\";; *) exec /usr/bin/id \"$@\";; esac\n", true);
        write(dir.resolve("fake/stat-answer"), "root:temper 640\n", false);
        write(etc().resolve("agent.env"), CANARY + "\n", false);
    }

    /// A stateful user unit: `fake/active` exists while the unit runs. `enable --now` starts a unit that is absent, inactive or failed (one start), `restart` always starts it,
    /// `is-active` answers from the state. Every start is one line in `fake/starts.log`: the count `temper-update` verify takes from the journal.
    private static final String FAKE_SYSTEMCTL = """
            #!/bin/sh
            echo "$*" >> "$FAKE_DIR/systemctl.log"
            case "$*" in
              *is-active*) if [ -f "$FAKE_DIR/active" ]; then cat "$FAKE_DIR/active"; [ -f "$FAKE_DIR/active-rc" ] && exit "$(cat "$FAKE_DIR/active-rc")"; exit 0; fi; echo inactive; exit 3;;
              *"enable --now"*) if [ ! -f "$FAKE_DIR/active" ] || grep -qx -e inactive -e failed "$FAKE_DIR/active"; then echo active > "$FAKE_DIR/active"; echo start >> "$FAKE_DIR/starts.log"; fi;;
              *restart*) echo active > "$FAKE_DIR/active"; echo start >> "$FAKE_DIR/starts.log";;
            esac
            exit 0
            """;

    /// the unit's `is-active` answer before the run (`null`: inactive, the unit is not running)
    void agentState(String state) throws IOException {
        var flag = dir.resolve("fake/active");

        if (state != null) {
            Files.writeString(flag, state + "\n");
        } else {
            Files.deleteIfExists(flag);
        }
    }

    /// the exit status `systemctl is-active` returns from now on, whatever the state file holds (a broken or unreachable systemctl)
    void isActiveExits(int rc) throws IOException { write(dir.resolve("fake/active-rc"), rc + "\n", false); }

    /// how many times the unit was started since the fixture was made
    int starts() throws IOException {
        var log = dir.resolve("fake/starts.log");

        return Files.exists(log) ? Files.readAllLines(log).size() : 0;
    }

    Path home() { return dir.resolve("home"); }
    Path etc() { return dir.resolve("etc"); }
    Path incoming() { return dir.resolve("incoming"); }
    Path installed() { return dir.resolve("lib/install/agent-install"); }
    Path systemctlLog() { return dir.resolve("fake/systemctl.log"); }

    List<String> systemctlCalls() throws IOException {
        return Files.exists(systemctlLog()) ? Files.readAllLines(systemctlLog()) : List.of();
    }

    List<String> keysCalls() throws IOException {
        var log = dir.resolve("fake/keys.log");

        return Files.exists(log) ? Files.readAllLines(log) : List.of();
    }

    /// The fake temper-keys refuses (exit `rc`) from now on.
    void keysRefuse(int rc) throws IOException { write(dir.resolve("fake/keys-rc"), rc + "\n", false); }

    void statAnswer(String answer) throws IOException { write(dir.resolve("fake/stat-answer"), answer + "\n", false); }

    private static void copy(Path from, Path to, boolean exec) throws IOException {
        Files.copy(from, to);
        Files.setPosixFilePermissions(to, PosixFilePermissions.fromString(exec ? "rwxr-xr-x" : "rw-r--r--"));
    }

    static void write(Path to, String text, boolean exec) throws IOException {
        Files.writeString(to, text);
        Files.setPosixFilePermissions(to, PosixFilePermissions.fromString(exec ? "rwxr-xr-x" : "rw-r--r--"));
    }

    /// The bundle's temper-terms: a python stub (agent-install runs it as `python3 -I`, as the real program's shebang does) that prints the two figures,
    /// or refuses (exit 83) when `refuse`.
    static String stubTerms(boolean refuse) {
        return refuse
               ? "import sys\nsys.stderr.write('temper-terms: terms-absent\\n')\nsys.exit(83)\n"
               : stubTerms(STUB_MAX, STUB_XMX, STUB_NON_HEAP);
    }

    /// The stub with the three figures the installer reads (memory_max, xmx, non_heap) given.
    static String stubTerms(String max, String xmx, String nonHeap) {
        return "import sys\nwords = ' '.join(sys.argv[1:])\nfigures = {'derive agent memory_max': '" + max + "', 'derive agent xmx': '" + xmx + "', 'derive agent non_heap': '" + nonHeap
               + "', 'derive agent git_max': '" + STUB_GIT_MAX + "'}\nif words not in figures:\n    sys.stderr.write('stub: ' + words + '\\n')\n    sys.exit(83)\nprint(figures[words])\n";
    }

    /// The bundle's temper-terms as the REAL program: a python launcher that runs the script and appends the non-root test seams
    /// (as TermsProgramReadsTheTermsTest does with a shell launcher).
    String realTerms() throws IOException {
        var terms = dir.resolve("fake/terms");
        var meminfo = dir.resolve("fake/meminfo");

        Files.copy(TERMS_FIXTURE, terms, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(meminfo, "MemTotal:       999999999999 kB\nMemFree:        999999999999 kB\nKReclaimable:   1000 kB\n");
        return "import runpy, sys\nsys.argv = ['temper-terms'] + sys.argv[1:] + ['--terms-file', '" + terms + "', '--meminfo-file', '" + meminfo + "']\nrunpy.run_path('" + TERMS_SCRIPT + "', run_name='__main__')\n";
    }

    /// `agent-<tip>.tar` under incoming/ holding `files` (name -> [text, exec]) plus `extra` tar arguments appended after the files; returns its path.
    Path bundle(String tip, String jar, String termsText, List<String> extraMembers) throws Exception {
        var stage = Files.createTempDirectory(dir, "stage");

        write(stage.resolve("agent.jar"), jar, false);
        write(stage.resolve("job.sh"), "#!/bin/sh\necho job " + jar + "\n", true);
        write(stage.resolve("temper-terms"), termsText, true);
        for (var m : extraMembers) {
            if (m.equals("link")) { Files.createSymbolicLink(stage.resolve("link"), Path.of("agent.jar")); }
            else if (m.equals("sub/x")) { Files.createDirectories(stage.resolve("sub")); write(stage.resolve("sub/x"), "x", false); }
            else { write(stage.resolve(m), "extra", false); }
        }

        var tar = incoming().resolve("agent-" + tip + ".tar");
        var command = new ArrayList<>(List.of("tar", "cf", tar.toString(), "-C", stage.toString(), "agent.jar", "job.sh", "temper-terms"));

        command.addAll(extraMembers);
        var made = HermeticProcess.start(HermeticProcess.builder(command).redirectErrorStream(true));
        var text = new String(made.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(made.waitFor(60, TimeUnit.SECONDS) && made.exitValue() == 0).as(text).isTrue();
        return tar;
    }

    Path bundle(String tip, String jar) throws Exception { return bundle(tip, jar, stubTerms(false), List.of()); }

    static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    Outcome run(String... args) throws Exception { return runWith(Map.of(), args); }

    Outcome runWith(Map<String, String> env, String... args) throws Exception {
        var command = new ArrayList<String>(List.of("bash", installed().toString()));

        command.addAll(List.of(args));

        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var e = builder.environment();

        e.put("PATH", dir.resolve("bin") + ":/usr/bin:/bin");
        e.put("HOME", home().toString());
        e.put("XDG_RUNTIME_DIR", dir.resolve("xdg").toString());
        e.put("TEMPER_ETC", etc().toString());
        e.put("FAKE_DIR", dir.resolve("fake").toString());
        e.putAll(env);

        var out = Files.createTempFile(dir, "out", ".txt");
        var err = Files.createTempFile(dir, "err", ".txt");
        var p = HermeticProcess.start(builder.redirectOutput(out.toFile()).redirectError(err.toFile()).redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null"))));

        if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new AssertionError("agent-install did not finish"); }
        return new Outcome(p.exitValue(), Files.readString(out), Files.readString(err));
    }

    Outcome live(Path bundle, String tip) throws Exception {
        return run("--bundle", bundle.toString(), "--sha256", sha256(bundle), "--live", tip);
    }

    /// Every path under home (not the root itself: it is the tests' own, and `isEmpty()` means nothing was created): type, mode, mtime (ns), content hash or link target. Equal snapshots = nothing changed.
    Map<String, String> snapshot() throws Exception {
        var map = new TreeMap<String, String>();

        try (Stream<Path> walk = Files.walk(home())) {
            for (var p : (Iterable<Path>) walk::iterator) {
                var rel = home().relativize(p).toString();

                if (rel.isEmpty()) { continue; }
                var attrs = Files.readAttributes(p, java.nio.file.attribute.PosixFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);

                if (Files.isSymbolicLink(p)) { map.put(rel, "link->" + Files.readSymbolicLink(p)); }
                else if (Files.isDirectory(p)) { map.put(rel, "dir " + PosixFilePermissions.toString(attrs.permissions()) + " " + attrs.lastModifiedTime().to(TimeUnit.NANOSECONDS)); }
                else { map.put(rel, "file " + PosixFilePermissions.toString(attrs.permissions()) + " " + attrs.lastModifiedTime().to(TimeUnit.NANOSECONDS) + " " + sha256(p)); }
            }
        }
        return map;
    }
}

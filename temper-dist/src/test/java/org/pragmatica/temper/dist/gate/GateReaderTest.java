package org.pragmatica.temper.dist.gate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;


/// The one-reader rule (CTO, 2026-12-04; found three times: S0A, lockout, G4): every host read in `temper-gate` goes through
/// one function returning read or absent, and refusing (83) when unreadable. Two halves: a text gate over the script that
/// fails on any host-read call or `OSError` handler outside the reader's marked region, and one behaviour test per read
/// site for "absent" and for "unreadable" (before, several merged the two into one outcome).
class GateReaderTest {
    static final Pattern FORBIDDEN = Pattern.compile("os\\.path\\.(exists|isdir|isfile|islink|lexists)\\b"
                                                     + "|(?<![\\w.])open\\("
                                                     + "|\\b(listdir|scandir)\\("
                                                     + "|\\bos\\.(open|fdopen|stat|lstat|fstat|walk|readlink|access)\\("
                                                     + "|\\.(read_text|read_bytes|is_file|is_dir|exists)\\("
                                                     + "|\\bsubprocess\\.(run|Popen|call|check_output|check_call)\\("
                                                     + "|\\bexcept\\b[^\\n]*\\b(OSError|IOError|EnvironmentError|"
                                                     + "FileNotFoundError|PermissionError|IsADirectoryError|"
                                                     + "NotADirectoryError|ProcessLookupError)\\b"
                                                     + "|\\bexcept\\s*:|\\bexcept\\s+\\(?(Base)?Exception\\b");

    @TempDir
    Path dir;

    GateFixture host;

    @BeforeEach
    void quietHost() throws Exception {
        host = new GateFixture(dir).process(1, 0, 0, "/init.scope", "systemd", 5000);
    }

    /// Every line of `script` outside the reader's `READER-BEGIN` .. `READER-END` region that matches [#FORBIDDEN].
    static List<String> offenders(String script) {
        var found = new ArrayList<String>();
        var inside = false;
        var lines = script.split("\n", -1);

        for (var i = 0; i < lines.length; i++) {
            if (lines[i].contains("READER-BEGIN")) inside = true;
            if (!inside && FORBIDDEN.matcher(lines[i]).find()) found.add("line " + (i + 1) + ": " + lines[i].strip());
            if (lines[i].contains("READER-END")) inside = false;
        }

        return found;
    }

    @Test
    void noHostReadOrOSErrorHandlerSitsOutsideTheReader() throws Exception {
        assertThat(offenders(Files.readString(GateFixture.GATE))).as("host reads outside the one reader").isEmpty();
    }

    @Test
    void theReaderRegionIsOneMarkedBlockHoldingHostRead() throws Exception {
        var script = Files.readString(GateFixture.GATE);
        var begin = script.indexOf("READER-BEGIN");
        var end = script.indexOf("READER-END");

        assertThat(script.indexOf("READER-BEGIN", begin + 1)).as("one begin marker").isEqualTo(-1);
        assertThat(script.indexOf("READER-END", end + 1)).as("one end marker").isEqualTo(-1);
        assertThat(begin).isPositive();
        assertThat(end).isGreaterThan(begin);
        assertThat(script.substring(begin, end)).contains("def host_read(");
    }

    @ParameterizedTest
    @ValueSource(strings = {"os.path.exists('/x')", "os.path.isdir('/x')", "os.path.isfile('/x')", "os.path.islink('/x')",
                            "os.path.lexists('/x')", "open('/x')", "os.listdir('/x')", "os.scandir('/x')", "os.open('/x', 0)",
                            "os.walk('/x')", "os.stat('/x')", "pathlib.Path('/x').read_text()", "subprocess.run(['x'])"})
    void aHostReadAddedElsewhere_failsTheTextGate(String call) throws Exception {
        var script = Files.readString(GateFixture.GATE) + "\n\ndef sneaky():\n    return " + call + "\n";

        assertThat(offenders(script)).as(call).anyMatch(l -> l.endsWith("return " + call));
    }

    @ParameterizedTest
    @ValueSource(strings = {"except OSError:", "except OSError as e:", "except (OSError, ValueError) as e:",
                            "except FileNotFoundError:", "except (ProcessLookupError, ValueError):", "except Exception:",
                            "except:"})
    void anOSErrorHandlerAddedElsewhere_failsTheTextGate(String handler) throws Exception {
        var script = Files.readString(GateFixture.GATE) + "\n\ndef sneaky():\n    try:\n        pass\n    " + handler + "\n        pass\n";

        assertThat(offenders(script)).as(handler).anyMatch(l -> l.endsWith(handler));
    }

    @Test
    void aHostReadInsideTheReader_isNotFlagged() throws Exception {
        var script = Files.readString(GateFixture.GATE).replaceFirst("(?m)^.*READER-BEGIN.*$", "$0\n    os.path.exists('/x')");

        assertThat(offenders(script)).isEmpty();
    }

    // ---- the cgroup tree

    @Test
    void anAbsentCgroupTree_is83() throws Exception {
        host.installed();
        deleteTree(dir.resolve("sys/fs/cgroup"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("cgroup tree absent");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/system.slice"})
    void anUnreadableCgroupDirectory_is83(String cgroup) throws Exception {
        host.cgroup("/system.slice").installed();
        var directory = dir.resolve("sys/fs/cgroup" + cgroup);

        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("-wx------"));
        assumeFalse(Files.isReadable(directory), "running as root: a directory without r is still listable");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("sys/fs/cgroup" + cgroup + " unreadable");
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    // ---- /proc

    @Test
    void aProcessThatVanishedBetweenTheTwoReads_isSkipped_notRefused() throws Exception {
        host.process(920, 1000, 1, "/system.slice/cron.service", "gone", 5000).installed();
        Files.delete(dir.resolve("proc/920/status"));
        Files.delete(dir.resolve("proc/920/stat"));
        Files.delete(dir.resolve("proc/920"));

        assertThat(host.run("--check", "reboot").rc()).as("a process that exits mid-walk is not residue").isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"status", "stat"})
    void anUnreadableProcFile_is83(String name) throws Exception {
        host.process(921, 1000, 1, "/system.slice/cron.service", "cron", 5000).installed();
        var file = dir.resolve("proc/921/" + name);

        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeFalse(Files.isReadable(file), "running as root: mode 000 is still readable");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("proc/921/" + name + " unreadable");
    }

    // ---- /etc/login.defs

    @Test
    void anAbsentLoginDefs_is83_neverTheDefault() throws Exception {
        host.process(922, 1000, 1, "/system.slice/cron.service", "c", 5000).installed();
        Files.delete(dir.resolve("etc/login.defs"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).as("no default UID_MIN stands in for a missing file").isEqualTo(83);
        assertThat(result.err()).contains("login.defs absent");
    }

    @Test
    void anUnreadableLoginDefs_is83_neverTheDefault() throws Exception {
        var file = dir.resolve("etc/login.defs");

        host.installed();
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeFalse(Files.isReadable(file), "running as root: mode 000 is still readable");
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("login.defs unreadable");
    }

    // ---- systemctl (the one command read)

    @Test
    void anAbsentSystemctl_is83_andSaysAbsent() throws Exception {
        host.unit(1002, "keeper.service", "/home/t/keeper.service")
            .process(903, 1002, 1, GateCheckTest.PERSISTENT, "keeper", 5000)
            .standing("unit 1002 keeper.service /home/t/keeper.service keep-killable\n")
            .installed();
        Files.delete(dir.resolve("systemctl"));
        var result = host.run("--check", "C7");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("systemctl absent");
    }

    // ---- races and malformed reads

    @ParameterizedTest
    @CsvSource({"open-esrch,state=absent", "read-esrch,state=absent", "open-eio,state=refuse 83", "read-eio,state=refuse 83"})
    void aReadThatFailsMidway_isAbsentOnlyWhenTheThingIsGone(String raceCase, String expected) throws Exception {
        var result = host.installed().races(raceCase);

        assertThat(result.err()).isEmpty();
        assertThat(result.out().strip()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"subdir-vanishes", "procs-vanish"})
    void aCgroupThatVanishesBetweenTwoReads_isSkipped_notRefused(String raceCase) throws Exception {
        host.cgroup("/system.slice").installed();
        var result = host.races(raceCase);

        assertThat(result.err()).isEmpty();
        assertThat(result.out()).startsWith("temper-gate: check reboot ok").endsWith("rc=0\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"status", "stat"})
    void aProcessWithOnlyOneOfItsTwoFilesLeft_isSkipped(String gone) throws Exception {
        host.process(923, 1000, 1, "/system.slice/cron.service", "half", 5000).installed();
        Files.delete(dir.resolve("proc/923/" + gone));

        assertThat(host.run("--check", "reboot").rc()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"notapid\n", "12 x\n", "1.5\n"})
    void aCgroupProcsHoldingNonIntegerText_is83_neverAnEmptyCgroup(String text) throws Exception {
        host.cgroup("/system.slice/cron.service").installed();
        host.write("sys/fs/cgroup/system.slice/cron.service/cgroup.procs", text);
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("cgroup.procs unreadable");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void aMalformedProcFile_is83_neverTrusted(int which) throws Exception {
        var malformed = List.of(List.of("status", "Name:\tx\n"),
                                List.of("status", "Uid:\tnotanumber\n"),
                                List.of("stat", "924 (x)\n"),
                                List.of("stat", "924 (x) S notanumber\n"))
                            .get(which);

        host.process(924, 1000, 1, "/system.slice/cron.service", "x", 5000).installed();
        host.write("proc/924/" + malformed.get(0), malformed.get(1));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("/proc/924 unreadable");
    }

    @Test
    void aSymlinkLoopAsLoginDefs_is83() throws Exception {
        host.installed();
        Files.delete(dir.resolve("etc/login.defs"));
        Files.createSymbolicLink(dir.resolve("etc/login.defs"), Path.of("login.defs"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("login.defs unreadable");
    }

    @Test
    void aSymlinkedLoginDefs_isFollowed() throws Exception {
        host.process(925, 400, 1, "/system.slice/cron.service", "c", 5000).installed();
        host.write("etc/login.defs.real", "UID_MIN 400\n");
        Files.delete(dir.resolve("etc/login.defs"));
        Files.createSymbolicLink(dir.resolve("etc/login.defs"), Path.of("login.defs.real"));

        assertThat(host.run("--check", "reboot").rc()).as("uid 400 is a login uid by the linked UID_MIN").isEqualTo(82);
    }

    @Test
    void aSymlinkedCgroupDirectory_isNotDescended() throws Exception {
        host.process(926, 1000, 1, "/system.slice/cron.service", "c", 5000).installed();
        Files.createSymbolicLink(dir.resolve("sys/fs/cgroup/alias.slice"), Path.of("system.slice"));
        var result = host.run("--check", "reboot");

        assertThat(result.rc()).isEqualTo(82);
        assertThat(result.out().lines().filter(l -> l.contains("pid=926"))).as("counted once, not again through the link").hasSize(1);
    }

    @Test
    void aDirectoryWithNoCgroupProcs_isNotACgroup() throws Exception {
        host.process(927, 500, 1, "/system.slice/cron.service", "c", 5000).installed();
        Files.createDirectories(dir.resolve("sys/fs/cgroup/user.slice/user-500.slice"));

        assertThat(host.run("--check", "reboot").rc()).as("uid 500 is not a login uid: no user-500 cgroup exists").isZero();
    }

    @Test
    void aSystemctlThatHangs_is83_notAHungGate() throws Exception {
        host.unit(1002, "keeper.service", "/home/t/keeper.service")
            .process(903, 1002, 1, GateCheckTest.PERSISTENT, "keeper", 5000)
            .standing("unit 1002 keeper.service /home/t/keeper.service keep-killable\n")
            .systemctl("exec sleep 120\n")
            .installed();
        var result = host.run("--check", "C7");

        assertThat(result.rc()).isEqualTo(83);
        assertThat(result.err()).contains("systemctl show keeper.service unreadable");
    }

    private static void deleteTree(Path root) throws Exception {
        try (var tree = Files.walk(root)) {
            tree.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }
}

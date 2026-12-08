package org.pragmatica.temper.v2.ops.oomd;

import org.pragmatica.temper.v2.ops.oomd.OomdHost.Outcome;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

import static org.pragmatica.temper.v2.ops.oomd.OomdHost.MARKER_ROW;
import static org.pragmatica.temper.v2.ops.oomd.OomdHost.MARKER_TEXT;
import static org.pragmatica.temper.v2.ops.oomd.OomdHost.ROWS;
import static org.pragmatica.temper.v2.ops.oomd.OomdHost.SLICE_ROW;
import static org.pragmatica.temper.v2.ops.oomd.OomdHost.SLICE_TEXT;
import static org.pragmatica.temper.v2.ops.oomd.OomdHost.USER_ROW;
import static org.pragmatica.temper.v2.ops.oomd.OomdHost.USER_TEXT;

/// `ops/v2/provision/oomd-dropins on|off` (CTO C-V2-LAYOUT-B item 3, C-OOMD-PLAN): the narrow root program the two C7 acts run. It writes
/// three fixed files under /etc/systemd (the user-manager and root-slice oomd defaults, and a marker that it started `systemd-oomd`) and
/// starts or stops `systemd-oomd`; nothing else. Each test below is one input against the invariant it names; every write and removal goes
/// through root-io (a symlinked unit directory is refused there), every host read through root-io's `host-read`.
class OomdDropinsTest {
    static final int USAGE = 2;
    static final int REFUSE = 12;
    static final int FAIL = 13;
    static final String LIST = "list-unit-files systemd-oomd.service --no-legend";
    static final String ACTIVE = "is-active systemd-oomd";
    static final List<String> DIRS = List.of("etc/systemd/system/user@.service.d", "etc/systemd/system/-.slice.d", "etc/systemd/system/systemd-oomd.service.d");

    @TempDir
    Path tmp;

    private OomdHost host(String... flags) throws Exception {
        var h = OomdHost.create(tmp);

        for (var f : flags) {
            h.flag(f);
        }
        return h;
    }

    /// I1: the argument list is exactly `on` or `off`.
    static Stream<List<String>> badArgv() {
        return Stream.of(List.of(), List.of("ON"), List.of("on", "--extra"), List.of("on", "off"), List.of(""), List.of("off", "x"), List.of("--help"), List.of("onn"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badArgv")
    void anyArgvButOneOfOnOrOffIsAUsageErrorThatChangesNothing(List<String> argv) throws Exception {
        var h = host("pkg");
        var out = h.run(argv.toArray(String[]::new));

        assertThat(out.rc()).as("<<argv %s is refused with usage (2)>> %s", argv, out.output()).isEqualTo(USAGE);
        assertThat(h.files()).as("<<a bad argv writes nothing>>").isEmpty();
        assertThat(h.calls()).as("<<a bad argv calls nothing>>").isEmpty();
    }

    /// The rows: exact bytes, mode 0644, the owner's own drop-in next to them untouched.
    @Test
    void onWritesTheThreeRowsExactlyAndStartsOomdWhenItWasStopped() throws Exception {
        var h = host("pkg");

        h.put("etc/systemd/system/user@.service.d/50-owner.conf", "# owner\n");
        var out = h.run("on");

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(h.get(USER_ROW)).isEqualTo(USER_TEXT);
        assertThat(h.get(SLICE_ROW)).isEqualTo(SLICE_TEXT);
        assertThat(h.get(MARKER_ROW)).as("<<the marker says oomd was inactive before>>").isEqualTo(MARKER_TEXT);
        assertThat(h.get("etc/systemd/system/user@.service.d/50-owner.conf")).as("<<the owner's drop-in is untouched>>").isEqualTo("# owner\n");
        for (var row : ROWS) {
            assertThat(Files.getPosixFilePermissions(h.root().resolve(row))).as("<<mode of %s>>", row).isEqualTo(PosixFilePermissions.fromString("rw-r--r--"));
        }
        assertThat(h.files().keySet()).as("<<nothing is written outside the table>>").containsExactlyInAnyOrder(ROWS.get(0), ROWS.get(1), ROWS.get(2),
                                                                                                           "etc/systemd/system/user@.service.d/50-owner.conf");
        assertThat(h.calls()).as("<<the reads, then one reload, then the start>>").containsExactly(LIST, ACTIVE, "daemon-reload", "start systemd-oomd");
        assertThat(h.flagged("active")).isTrue();
    }

    /// I5: oomd that was running before `on` is not started, not marked, and `off` leaves it running.
    @Test
    void onWithOomdAlreadyRunningWritesNoMarkerAndOffNeverStopsIt() throws Exception {
        var h = host("pkg", "active");
        var on = h.run("on");

        assertThat(on.rc()).as(on.output()).isZero();
        assertThat(h.has(MARKER_ROW)).as("<<no marker: on did not start oomd>>").isFalse();
        assertThat(h.has(USER_ROW)).isTrue();
        assertThat(h.calls()).as("<<no start call>>").containsExactly(LIST, ACTIVE, "daemon-reload");

        var off = h.run("off");

        assertThat(off.rc()).as(off.output()).isZero();
        assertThat(h.files()).as("<<off removed what on wrote>>").isEmpty();
        assertThat(h.calls()).as("<<off never stops an oomd on did not start>>").doesNotContain("stop systemd-oomd");
        assertThat(h.flagged("active")).isTrue();
    }

    /// I4: on again changes nothing: no rewrite (same inode, same mtime), no systemctl act.
    @Test
    void onTwiceChangesNothing() throws Exception {
        var h = host("pkg");

        assertThat(h.run("on").rc()).isZero();
        var before = stamps(h);
        var calls = h.calls().size();
        var again = h.run("on");

        assertThat(again.rc()).as(again.output()).isZero();
        assertThat(stamps(h)).as("<<the second on rewrote no row>>").isEqualTo(before);
        assertThat(h.calls().subList(calls, h.calls().size())).as("<<the second on only reads>>").containsExactly(LIST, ACTIVE);
    }

    private static Map<String, String> stamps(OomdHost h) throws Exception {
        var out = new TreeMap<String, String>();

        for (var row : ROWS) {
            var a = Files.readAttributes(h.root().resolve(row), java.nio.file.attribute.BasicFileAttributes.class);

            out.put(row, a.fileKey() + " " + a.lastModifiedTime().to(TimeUnit.NANOSECONDS));
        }
        return out;
    }

    /// I3 and I5: off takes out exactly the three rows, stops the oomd that on started (marker last), and the files left are the start files.
    @Test
    void offAfterOnLeavesTheFilesItFoundAndStopsTheOomdItStarted() throws Exception {
        var h = host("pkg");

        h.put("etc/systemd/system/user@.service.d/50-owner.conf", "# owner\n");
        var before = h.files();

        assertThat(h.run("on").rc()).isZero();
        var calls = h.calls().size();
        var off = h.run("off");

        assertThat(off.rc()).as(off.output()).isZero();
        assertThat(h.files()).as("<<off leaves exactly the files on found>>").isEqualTo(before);
        assertThat(h.calls().subList(calls, h.calls().size())).as("<<stop, then one reload>>").containsExactly("stop systemd-oomd", "daemon-reload");
        assertThat(h.flagged("active")).as("<<oomd is stopped again>>").isFalse();

        var second = h.run("off");

        assertThat(second.rc()).as("<<off again is a no-op>> " + second.output()).isZero();
        assertThat(h.calls().size()).as("<<the second off made no call>>").isEqualTo(calls + 2);
    }

    /// I3: a row that is not ours stays, whichever verb, and the refusal comes before any change.
    static Stream<String> foreignBytes() {
        return Stream.of("[Slice]\nManagedOOMSwap=no\n", SLICE_TEXT + "\n", SLICE_TEXT.substring(0, SLICE_TEXT.length() - 1), "");
    }

    @ParameterizedTest
    @MethodSource("foreignBytes")
    void onOverARowThatIsNotOursRefusesAndWritesNothing(String foreign) throws Exception {
        var h = host("pkg");

        h.put(SLICE_ROW, foreign);
        var out = h.run("on");

        assertThat(out.rc()).as("<<a foreign row is refused before any write>> " + out.output()).isEqualTo(REFUSE);
        assertThat(h.get(SLICE_ROW)).as("<<the foreign bytes stay>>").isEqualTo(foreign);
        assertThat(h.files().keySet()).as("<<no other row was written>>").containsExactly(SLICE_ROW);
        assertThat(h.acts()).as("<<no systemctl act>>").isEmpty();
    }

    @ParameterizedTest
    @MethodSource("foreignBytes")
    void offOverARowThatIsNotOursRefusesAndRemovesNothing(String foreign) throws Exception {
        var h = host("pkg");

        assertThat(h.run("on").rc()).isZero();
        var acts = h.acts();

        h.put(USER_ROW, foreign);
        var out = h.run("off");

        assertThat(out.rc()).as("<<off refuses a row it did not write>> " + out.output()).isEqualTo(REFUSE);
        assertThat(h.get(USER_ROW)).as("<<the foreign bytes stay>>").isEqualTo(foreign);
        assertThat(h.has(SLICE_ROW) && h.has(MARKER_ROW)).as("<<the other rows stay: refused before any removal>>").isTrue();
        assertThat(h.acts()).as("<<off made no act>>").isEqualTo(acts);
    }

    /// I3 for the MARKER row (v265b m27): a marker with other bytes is not ours, so `on` and `off` refuse, whichever the state of oomd; `off` never
    /// stops an oomd for a marker it did not write and never deletes that file.
    static Stream<String> foreignMarkerBytes() {
        return Stream.of("# written by the owner\n", MARKER_TEXT + "\n", MARKER_TEXT.substring(0, MARKER_TEXT.length() - 1), "");
    }

    @ParameterizedTest
    @MethodSource("foreignMarkerBytes")
    void onOverAMarkerThatIsNotOursRefusesAndChangesNothing(String foreign) throws Exception {
        var h = host("pkg");

        h.put(MARKER_ROW, foreign);
        var out = h.run("on");

        assertThat(out.rc()).as("<<a foreign marker is refused before any write>> " + out.output()).isEqualTo(REFUSE);
        assertThat(h.get(MARKER_ROW)).as("<<the foreign marker bytes stay>>").isEqualTo(foreign);
        assertThat(h.files().keySet()).as("<<no row was written>>").containsExactly(MARKER_ROW);
        assertThat(h.acts()).as("<<no systemctl act>>").isEmpty();
    }

    @ParameterizedTest
    @MethodSource("foreignMarkerBytes")
    void offOverAMarkerThatIsNotOursRefusesStopsNothingAndRemovesNothing(String foreign) throws Exception {
        var h = host("pkg");

        assertThat(h.run("on").rc()).isZero();
        var acts = h.acts();

        h.put(MARKER_ROW, foreign);
        var out = h.run("off");

        assertThat(out.rc()).as("<<off refuses a marker it did not write>> " + out.output()).isEqualTo(REFUSE);
        assertThat(h.get(MARKER_ROW)).as("<<the foreign marker stays>>").isEqualTo(foreign);
        assertThat(h.has(USER_ROW) && h.has(SLICE_ROW)).as("<<the rows stay: refused before any removal>>").isTrue();
        assertThat(h.acts()).as("<<off stopped nothing and reloaded nothing>>").isEqualTo(acts);
        assertThat(h.flagged("active")).as("<<oomd still runs>>").isTrue();
    }

    /// I2: a unit directory that is a link (to anywhere) is refused before ANY write: rc 12, the link's target and the other rows untouched.
    static Stream<String> unitDirectories() {
        return DIRS.stream();
    }

    @ParameterizedTest
    @MethodSource("unitDirectories")
    void onWithALinkedUnitDirectoryRefusesBeforeAnyWrite(String dir) throws Exception {
        var h = host("pkg");

        OomdHost.dir(h.root().resolve(dir).getParent());
        Files.createSymbolicLink(h.root().resolve(dir), h.decoy());
        var out = h.run("on");

        assertThat(out.rc()).as("<<a linked %s is refused with nothing changed (12, not 13)>> %s", dir, out.output()).isEqualTo(REFUSE);
        assertThat(h.names(h.decoy())).as("<<nothing lands behind the link>>").isEmpty();
        assertThat(h.files()).as("<<no row was written anywhere>>").isEmpty();
        assertThat(h.acts()).as("<<no systemctl act>>").isEmpty();
    }

    @ParameterizedTest
    @MethodSource("unitDirectories")
    void offWithALinkedUnitDirectoryRefusesAndTouchesNothing(String dir) throws Exception {
        var h = host("pkg");

        assertThat(h.run("on").rc()).isZero();
        var acts = h.acts();
        var behind = h.decoy().resolve("moved");

        Files.move(h.root().resolve(dir), behind);
        Files.createSymbolicLink(h.root().resolve(dir), behind);
        var before = h.names(h.decoy());
        var out = h.run("off");

        assertThat(out.rc()).as("<<a linked %s is refused (12)>> %s", dir, out.output()).isEqualTo(REFUSE);
        assertThat(h.names(h.decoy())).as("<<the file behind the link stays>>").isEqualTo(before);
        assertThat(h.files().keySet()).as("<<the rows in the other directories stay>>").hasSize(2);
        assertThat(h.acts()).as("<<off made no act>>").isEqualTo(acts);
    }

    /// I6: no package, no fallback: refused with nothing written and no installer called.
    @Test
    void onWithoutThePackageRefusesAndNeverInstalls() throws Exception {
        var h = host();
        var out = h.run("on");

        assertThat(out.rc()).as("<<no systemd-oomd package: REFUSE, nothing changed>> " + out.output()).isEqualTo(REFUSE);
        assertThat(out.output()).startsWith("REFUSE");
        assertThat(h.files()).isEmpty();
        assertThat(h.calls()).as("<<one read and nothing else>>").containsExactly(LIST);
    }

    /// I7: 12 means nothing was changed. A failure after the first write is 13 and names what was written.
    @Test
    void aReloadThatFailsAfterTheWritesIsFailNamingTheWrittenRows() throws Exception {
        var h = host("pkg", "fail-reload");
        var out = h.run("on");

        assertThat(out.rc()).as("<<a failure after a write is FAIL (13), never REFUSE>> " + out.output()).isEqualTo(FAIL);
        assertThat(out.output()).startsWith("FAIL");
        for (var row : ROWS) {
            assertThat(out.output()).as("<<names the written %s>>", row).contains("/" + row);
            assertThat(h.has(row)).isTrue();
        }
    }

    @Test
    void aStartThatFailsIsFailAndARerunWithoutTheFaultFinishesTheJob() throws Exception {
        var h = host("pkg", "fail-start");
        var out = h.run("on");

        assertThat(out.rc()).as(out.output()).isEqualTo(FAIL);
        Files.delete(h.base.resolve("fake/fail-start"));
        var again = h.run("on");

        assertThat(again.rc()).as(again.output()).isZero();
        assertThat(h.flagged("active")).as("<<the rerun started oomd>>").isTrue();
        assertThat(h.has(MARKER_ROW)).as("<<the marker survived the failed start>>").isTrue();
    }

    @Test
    void aStopThatFailsKeepsTheMarkerSoTheRetryStillStopsOomd() throws Exception {
        var h = host("pkg");

        assertThat(h.run("on").rc()).isZero();
        h.flag("fail-stop");
        var out = h.run("off");

        assertThat(out.rc()).as(out.output()).isEqualTo(FAIL);
        assertThat(h.has(MARKER_ROW)).as("<<the marker stays while oomd runs>>").isTrue();
        Files.delete(h.base.resolve("fake/fail-stop"));
        var retry = h.run("off");

        assertThat(retry.rc()).as(retry.output()).isZero();
        assertThat(h.flagged("active")).as("<<the retry stopped oomd>>").isFalse();
        assertThat(h.files()).isEmpty();
    }

    /// I2/I8: the program judges its own chain and root-io's before it reads or writes anything: a group/other-writable directory on either
    /// chain is refused (12) with no row written and no systemctl call, for both verbs.
    static Stream<String> chainDirectories() {
        return Stream.of("on:ops/provision", "off:ops/provision", "on:ops/lib", "off:ops/lib");
    }

    @ParameterizedTest
    @MethodSource("chainDirectories")
    void aWritableDirectoryOnTheProgramsChainIsRefusedBeforeAnyReadOrWrite(String verbAndDir) throws Exception {
        var verb = verbAndDir.substring(0, verbAndDir.indexOf(':'));
        var dir = verbAndDir.substring(verbAndDir.indexOf(':') + 1);
        var h = host("pkg");

        Files.setPosixFilePermissions(h.base.resolve(dir), PosixFilePermissions.fromString("rwxr-xrwx"));
        var out = h.run(verb);

        assertThat(out.rc()).as("<<%s with a world-writable %s is refused (12)>> %s", verb, dir, out.output()).isEqualTo(REFUSE);
        assertThat(h.files()).as("<<no row was written>>").isEmpty();
        assertThat(h.calls()).as("<<no systemctl call was made>>").isEmpty();
    }

    /// I7: a stop after the first write is FAIL, not REFUSE. The reload hangs on a file latch; SIGTERM, then the latch is released.
    @Test
    void aSigtermAfterTheFirstWriteIsFailNamingTheWrittenRows() throws Exception {
        var h = host("pkg", "hang-reload");
        var process = h.start("on");

        for (var i = 0; i < 1000 && !h.flagged("reload-started"); i++) {
            TimeUnit.MILLISECONDS.sleep(20);
        }
        assertThat(h.flagged("reload-started")).as("<<the program is inside the reload>>").isTrue();
        // Process.destroy() also closes the parent's pipe ends, so the later read throws "Stream closed"; the handle sends only SIGTERM.
        process.toHandle().destroy();
        h.flag("release");
        var output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as("<<a signal after a write is FAIL (13)>> " + output).isEqualTo(FAIL);
        assertThat(output).contains("/" + USER_ROW).contains("/" + SLICE_ROW);
    }

    /// The program is listed for the root-io gate and shipped executable.
    @Test
    void theRootIoGateListsTheProgramAndItIsExecutable() throws Exception {
        assertThat(Files.readAllLines(OomdHost.OPS.resolve("gate-scripts.txt"))).as("<<gate-scripts.txt names provision/oomd-dropins>>").contains("provision/oomd-dropins");
        assertThat(OomdHost.PROGRAM).isExecutable();
    }

    /// The two C7 acts of the gate rows call this very path with the verb pinned.
    @Test
    void theC7ActsNameTheInstalledPathOfThisProgram() throws Exception {
        var rows = Files.readString(OomdHost.OPS.resolve("gate/rows/host-gates.rows"));

        assertThat(rows).contains("act: gate /usr/local/lib/temper-v2/provision/oomd-dropins on |", "act: gate /usr/local/lib/temper-v2/provision/oomd-dropins off |");
        assertThat(OomdHost.PROGRAM.toString()).endsWith("ops/v2/provision/oomd-dropins");
    }
}

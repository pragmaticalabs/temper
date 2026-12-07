package org.pragmatica.temper.v2.ops.gate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// The act form `temper-gate <row> -- <argv...>` (B2, design 13.4.4 steps 1-7; bigbang-plan S1, S2). Every refusal test
/// asserts the exec seam saw nothing: the harness replaces the one exec call with a recorder, and "no exec" is an empty record
/// file, never an empty stdout.
///
/// Failure inputs, by test: an argv not in the row ([#anArgvNotInTheRow_is81_withNoExec]), a prefix of the row's argv
/// ([#aPrefixOfTheRowsArgv_is81_withNoExec], [#noArgv_is81]), a hole of the wrong type or starting with a dash
/// ([#aHoleOfTheWrongType_is81], a value outside the one token class: [#aHoleStartingWithADash_is83_namingTheHole],
/// [#aHoleValueOutsideItsClass_is83_namingTheHole_withNoExec]; a gate outside the install prefix:
/// [#aGateInstalledOutsideThePrefix_is83_withNoExec_inTheActForm]), an argv of another row ([#anArgvOfAnotherRow_is81_orIs87]),
/// a dropped row id ([#aDroppedRowId_is83_withNoExec]), a caller that is not uid temper ([#aCallerThatIsNotUidTemper_is84],
/// [#aMissingTemperLogin_is84], [#theCallerIsRefusedBeforeAnySourceIsRead]), a flipped byte of an installed input
/// ([#aFlippedByteOfAnInstalledInput_is83_beforeTheAct]), the check re-run through the one evaluator
/// ([#aFailingCondition_is82_withNoExec_andTheResidueIsPrinted]), the target identity ([#aTargetThatDoesNotMatch_is85],
/// [#aTargetNoReaderCanEvaluate_is85]), the bytes bound ([#aBytesHoleAboveTheBound_is81], [#anUncappedSlice_is82],
/// [#aBytesRowWithNoBound_is83]), the exec itself ([#theExecVectorIsTheTemplateWithTheValidatedHoles],
/// [#theRealExecStartsFromADeterministicState]), the ledger ([#aTornLedgerLastLine_is83_inBothForms],
/// [#theActFormNeverWrites], [#concurrentActsLeaveTheLedgerAndInputsUntouched]).
class GateActTest {
    static final Path ACT_HARNESS = Path.of("src", "test", "resources", "gate", "gate_act_harness.py").toAbsolutePath();

    static final String CID = "a".repeat(64);
    static final String SHA = "0123456789abcdef".repeat(4);
    static final String TS = "2026-12-04T10:20:30Z";
    static final String PASSWD = "root:x:0:0:root:/root:/bin/bash\ntemper:x:1001:1001::/home/temper:/bin/bash\n";
    static final String SYSTEMD_RUN = "/usr/bin/systemd-run";
    static final String BOUND = "bound: bytes <= memory.max(user.slice) + 1073741824, read at the call; an uncapped slice (`max`) refuses 82\n";

    /// Read-kind rows (no condition) carry the act-matching cases; `reboot`, `C1`, `capped-row` (ROWS) carry the rest.
    static final String ACT_ROWS = GateFixture.ROWS + """

            id: h-cid
            kind: read
            act: gate /usr/bin/docker -H unix:///var/run/docker.sock stop {cid} | target: the host

            id: h-num
            kind: read
            act: gate /usr/local/lib/temper-gate/probe {bytes} {bytes} | target: the host
            """ + BOUND + """

            id: h-ts
            kind: read
            act: gate /usr/local/lib/temper-gate/events --since {ts} --until {ts} | target: none (a bounded read, P-10)

            id: h-sha
            kind: read
            act: gate /usr/local/lib/temper-gate/deploy {sha256} | target: the host

            id: h-unit
            kind: read
            act: gate /usr/bin/systemctl stop {unit:a.service|b@c.service} | target: the host

            id: h-two
            kind: read
            act: gate /usr/local/lib/temper-gate/two one | target: the host
            act: gate /usr/local/lib/temper-gate/two two {bytes} {bytes} | target: the same
            """ + BOUND + """

            id: h-bytes
            kind: read
            act: gate /usr/local/lib/temper-gate/alloc {bytes} | target: the driver unit
            """ + BOUND + """

            id: h-lit
            kind: read
            act: gate /usr/bin/tool {cid} | target: the host
            act: gate /usr/bin/tool --now | target: the same

            id: h-prov
            kind: read
            act: gate /usr/local/lib/temper-v2/provision/oomd-dropins on | target: the host
            act: gate /usr/local/lib/temper-v2/provision/oomd-dropins off | target: the same

            id: h-nobound
            kind: read
            act: gate /usr/local/lib/temper-gate/alloc {bytes} | target: the driver unit

            id: t-frag
            kind: read
            act: gate /usr/bin/systemctl restart temperd.service | target: the unit's `FragmentPath` = `/etc/systemd/system/temperd.service`
            act: gate /usr/bin/systemctl stop temperd.service | target: the same

            id: t-prose
            kind: read
            act: gate /usr/bin/systemctl stop kiln.service | target: the id recorded as `kiln-pg` in Standing(bigboy)

            id: t-user
            kind: read
            act: gate /usr/bin/systemctl --user restart temperd.service | target: the unit's `FragmentPath` = `/etc/systemd/system/temperd.service`
            act: gate /usr/bin/systemctl --machine=m restart temperd.service | target: the same

            id: residue-row
            kind: reaching
            act: gate /usr/bin/true | target: the host

            id: h-builtin
            kind: read
            act: gate @drop-ins apply | target: the host
            """;

    @TempDir
    Path dir;

    GateFixture host;

    /// The write trap's control: when set, the harness itself tries this write and the trap must end it.
    String selftest;

    /// When set, the gate file the harness loads (a copy at another place); null: the fixture's own install.
    Path gateOverride;

    @BeforeEach
    void installedQuietHostWithActRows() throws Exception {
        host = new GateFixture(dir).cgroup("/user.slice");
        host.write("etc/passwd", PASSWD);
        host.write("etc/temper/host-gates.rows", ACT_ROWS).installed();
        installGateProgramsOfTheRows();
        host.write("sys/fs/cgroup/user.slice/memory.max", "1000000\n");
        host.systemctl("""
                       if [ "$1 $2 $3" = "show --property=FragmentPath --value" ]; then
                           cat "$ROOT/frag.$unit" 2>/dev/null
                           exit 0
                       fi
                       exit 1
                       """);
        host.write("frag.temperd.service", "/etc/systemd/system/temperd.service\n");
        host.write("proc/1/limits", "Limit                     Soft Limit           Hard Limit           Units\n"
                                    + "Max cpu time              unlimited            unlimited            seconds\n");
    }

    /// Every program the fixture rows name under `<prefix>/gate/` is installed (root-owned in the fixture's terms, 0755): the gate execs nothing
    /// under the prefix that is not (C-V2-LAYOUT-B). `provision/` and `gate/lib/` programs are installed by the tests that exercise them.
    private void installGateProgramsOfTheRows() throws IOException {
        var m = Pattern.compile("/usr/local/lib/temper-v2/gate/[a-z-]+(?= )").matcher(ACT_ROWS);

        while (m.find()) {
            var program = dir.resolve(m.group().substring(1));

            installProgram(program, "rwxr-xr-x");
        }
    }

    /// A program the gate may exec: every directory from the fixture root down to it 0755 (the gate walks them all, C-V245-R1 F1; the host's umask may be
    /// 002, so the modes are set, not inherited), the file with `mode`.
    private void installProgram(Path program, String mode) throws IOException {
        var parents = new ArrayList<Path>();

        for (var d = program.getParent(); !d.equals(dir); d = d.getParent()) {
            parents.addFirst(d);
        }

        for (var d : parents) {
            Files.createDirectories(d);
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
        }

        Files.writeString(program, "#!/bin/sh\n");
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString(mode));
    }

    // ---- the harness ------------------------------------------------------------------------------------------------

    private GateFixture.Result act(int uid, String sudoUid, String row, String... argv) throws Exception {
        return launch("record", uid, sudoUid, SYSTEMD_RUN, row, argv);
    }

    private GateFixture.Result asTemper(String row, String... argv) throws Exception {
        return act(0, "1001", row, argv);
    }

    private GateFixture.Result launch(String exec, int uid, String sudoUid, String systemdRun, String row, String... argv) throws Exception {
        var config = """
                     {"self_pid": %d, "owner": "root-as-self", "uid": %d, "sudo_uid": %s, "exec": "%s", "log": "%s", "systemd_run": "%s", "selftest": %s}"""
                .formatted(host.selfPid,
                           uid,
                           sudoUid == null
                           ? "null"
                           : "\"" + sudoUid + "\"",
                           exec,
                           log(),
                           systemdRun,
                           selftest == null
                           ? "null"
                           : "\"" + selftest + "\"");
        var command = new ArrayList<>(List.of("python3", "-I", ACT_HARNESS.toString(), (gateOverride == null ? host.gate() : gateOverride).toString(), dir.toString(), config, row, "--"));

        command.addAll(List.of(argv));

        return GateFixture.launch(command);
    }

    private Path log() {
        return dir.resolve("exec.record");
    }

    /// One recorded exec per block: the lines between the start and its `end`.
    private List<List<String>> execs() throws IOException {
        var blocks = new ArrayList<List<String>>();

        if (!Files.exists(log())) return blocks;
        var current = new ArrayList<String>();

        for (var line : Files.readAllLines(log())) {
            if (line.equals("end")) {
                blocks.add(current);
                current = new ArrayList<>();
            } else {
                current.add(line);
            }
        }

        return blocks;
    }

    private List<String> theOneExec() throws IOException {
        assertThat(execs()).as("exactly one exec").hasSize(1);

        return execs().getFirst();
    }

    private void refused(GateFixture.Result result, int code) throws IOException {
        assertThat(result.rc()).as(result.err()).isEqualTo(code);
        assertThat(result.err()).startsWith("temper-gate: refuse " + code + " ");
        assertThat(execs()).as("no exec happened").isEmpty();
    }

    // ---- step 7 and the positive cases ------------------------------------------------------------------------------

    @Test
    void theExecVectorIsTheTemplateWithTheValidatedHoles() throws Exception {
        var result = asTemper("reboot", "/usr/bin/systemctl", "reboot");

        assertThat(result.rc()).as(result.err()).isZero();
        var exec = theOneExec();
        var argv = exec.stream().filter(l -> l.startsWith("argv ")).toList();

        assertThat(exec.getFirst()).isEqualTo("path " + SYSTEMD_RUN);
        assertThat(argv).containsExactly("argv " + SYSTEMD_RUN, "argv --scope", "argv --quiet", "argv --collect", "argv --slice=system.slice",
                                         "argv --unit=temper-gate-reboot-4000", "argv --", "argv /usr/bin/systemctl", "argv reboot");
        assertThat(exec.stream().filter(l -> l.startsWith("env "))).containsExactly("env LANG=C", "env PATH=/usr/sbin:/usr/bin");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            h-cid  | /usr/bin/docker -H unix:///var/run/docker.sock stop %CID%
            h-num  | /usr/local/lib/temper-gate/probe 4242 1234567
            h-ts   | /usr/local/lib/temper-gate/events --since %TS% --until %TS%
            h-sha  | /usr/local/lib/temper-gate/deploy %SHA%
            h-unit | /usr/bin/systemctl stop a.service
            h-unit | /usr/bin/systemctl stop b@c.service
            h-two  | /usr/local/lib/temper-gate/two one
            h-two  | /usr/local/lib/temper-gate/two two 9 10
            drift-read | /usr/local/lib/temper-v2/gate/drift-read
            """)
    void everyHoleTypeAndEveryActOfARow_execsTheMatchedArgvAndNothingElse(String row, String line) throws Exception {
        var argv = line.replace("%CID%", CID).replace("%TS%", TS).replace("%SHA%", SHA).trim().split(" ");
        var result = asTemper(row.trim(), argv);

        assertThat(result.rc()).as(result.err()).isZero();
        var tail = theOneExec().stream().filter(l -> l.startsWith("argv ")).skip(7).toList();

        assertThat(tail).as("byte-equal to the matched argv").containsExactlyElementsOf(java.util.Arrays.stream(argv).map(t -> "argv " + t).toList());
    }

    @Test
    void theCallerMayBeRootItself_withNoSudoUid() throws Exception {
        assertThat(act(0, null, "reboot", "/usr/bin/systemctl", "reboot").rc()).isZero();
        assertThat(execs()).hasSize(1);
    }

    // ---- step 4: the argv ---------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            capped-row | /usr/local/lib/temper-v2/gate/capped-row apply --extra
            capped-row | /usr/local/lib/temper-v2/gate/capped-row apply ;
            capped-row | /usr/local/lib/temper-v2/gate/capped-row apply x
            capped-row | /usr/local/lib/temper-v2/gate/capped-row
            capped-row | /usr/local/lib/temper-v2/gate/capped-row apply apply
            capped-row | /usr/local/lib/temper-v2/gate/capped-row applyX
            capped-row | /usr/local/lib/temper-v2/gate/capped-ro apply
            capped-row | /bin/sh -c apply
            reboot    | /usr/bin/systemctl reboot --force
            reboot    | /usr/bin/systemctl reboot now
            reboot    | /usr/bin/systemctl poweroff
            reboot    | systemctl reboot
            reboot    | /usr/bin/systemctl reboot;reboot
            """)
    void anArgvNotInTheRow_is81_withNoExec(String row, String line) throws Exception {
        refused(asTemper(row.trim(), line.trim().split(" ")), 81);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            reboot    | /usr/bin/systemctl
            capped-row | /usr/local/lib/temper-v2/gate/capped-row
            h-two     | /usr/local/lib/temper-gate/two two 9
            h-num     | /usr/local/lib/temper-gate/probe 4242
            """)
    void aPrefixOfTheRowsArgv_is81_withNoExec(String row, String line) throws Exception {
        refused(asTemper(row.trim(), line.trim().split(" ")), 81);
    }

    @Test
    void noArgv_is81() throws Exception {
        refused(asTemper("reboot"), 81);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            h-num  | /usr/local/lib/temper-gate/probe 0 1
            h-num  | /usr/local/lib/temper-gate/probe 01 1
            h-num  | /usr/local/lib/temper-gate/probe 12345678901 1
            h-num  | /usr/local/lib/temper-gate/probe 4x 1
            h-num  | /usr/local/lib/temper-gate/probe +4 1
            h-num  | /usr/local/lib/temper-gate/probe 1_0 1
            h-num  | /usr/local/lib/temper-gate/probe \u0664 1
            h-num  | /usr/local/lib/temper-gate/probe 4 007
            h-num  | /usr/local/lib/temper-gate/probe 4 +5
            h-num  | /usr/local/lib/temper-gate/probe 4 1_0
            h-num  | /usr/local/lib/temper-gate/probe 4 \u0664
            h-num  | /usr/local/lib/temper-gate/probe 4 123456789012345678901
            h-num  | /usr/local/lib/temper-gate/probe 4 x
            h-cid  | /usr/bin/docker -H unix:///var/run/docker.sock stop %UP%
            h-cid  | /usr/bin/docker -H unix:///var/run/docker.sock stop %SHORT%
            h-cid  | /usr/bin/docker stop %CID%
            h-cid  | /usr/bin/docker -H unix:///run/docker.sock stop %CID%
            h-sha  | /usr/local/lib/temper-gate/deploy %UP%
            h-ts   | /usr/local/lib/temper-gate/events --since 2026-12-04T10:20:30 --until %TS%
            h-ts   | /usr/local/lib/temper-gate/events --since %TS% --until 2026-12-04
            h-unit | /usr/bin/systemctl stop c.service
            h-unit | /usr/bin/systemctl stop a.service,b@c.service
            h-unit | /usr/bin/systemctl stop A.service
            """)
    void aHoleOfTheWrongType_is81(String row, String line) throws Exception {
        var argv = line.replace("%CID%", CID).replace("%TS%", TS).replace("%UP%", CID.toUpperCase()).replace("%SHORT%", "a".repeat(63)).trim().split(" ");

        refused(asTemper(row.trim(), argv), 81);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            h-cid  | /usr/bin/docker -H unix:///var/run/docker.sock stop --all
            h-num  | /usr/local/lib/temper-gate/probe -1 5
            h-num  | /usr/local/lib/temper-gate/probe 5 -1
            h-unit | /usr/bin/systemctl stop -a.service
            """)
    void aHoleStartingWithADash_is83_namingTheHole(String row, String line) throws Exception {
        var result = asTemper(row.trim(), line.trim().split(" "));

        refused(result, 83);
        assertThat(result.err()).contains("is outside the class of hole {");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            drift-read | /usr/bin/systemctl reboot
            reboot     | /usr/local/lib/temper-v2/gate/drift-read
            h-two      | /usr/bin/systemctl reboot
            h-cid      | /usr/local/lib/temper-v2/gate/capped-row apply
            C1         | /usr/bin/systemctl reboot
            """)
    void anArgvOfAnotherRow_is81_orIs87(String row, String line) throws Exception {
        var result = asTemper(row.trim(), line.trim().split(" "));

        refused(result, row.trim().equals("C1") ? 87 : 81);
    }

    @Test
    void theArgvOfAnotherRow_isMatchedInThatRowOnly() throws Exception {
        assertThat(asTemper("drift-read", "/usr/local/lib/temper-v2/gate/drift-read").rc()).isZero();
        Files.delete(log());
        refused(asTemper("reboot", "/usr/local/lib/temper-v2/gate/drift-read"), 81);
    }

    @Test
    void aRowThatIsNotThere_is80() throws Exception {
        refused(asTemper("no-such-row", "/usr/bin/systemctl", "reboot"), 80);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sockwatch-stop", "aether-terminate", "v1-closed-read", "controller-hosts-read", "v1-controller-restart",
                            "kiln-stop", "temper-pg-recreate", "s3a-rollback", "temperd-stop", "unseed", "seed-host", "controller-deploy"})
    void aDroppedRowId_is83_withNoExec(String id) throws Exception {
        host.write("etc/temper/host-gates.rows",
                   ACT_ROWS + "\nid: %s\nkind: read\nact: gate /usr/local/lib/temper-gate/%s | target: the host\n".formatted(id, id))
            .installed();
        refused(asTemper(id, "/usr/local/lib/temper-gate/" + id), 83);
    }

    // ---- step 1: the caller -------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(nullValues = "NONE", textBlock = """
            1001, 1001
            1001, NONE
            1000, 1001
            1002, NONE
            0,    1000
            0,    0
            0,    1002
            0,    abc
            0,    ''
            0,    -1
            0,    01001
            0,    +1001
            0,    1_001
            0,    \u0661001
            0,    1001x
            """)
    void aCallerThatIsNotUidTemper_is84(int uid, String sudoUid) throws Exception {
        refused(act(uid, sudoUid, "reboot", "/usr/bin/systemctl", "reboot"), 84);
    }

    @Test
    void aMissingTemperLogin_is84() throws Exception {
        host.write("etc/passwd", "root:x:0:0:root:/root:/bin/bash\ntempest:x:1001:1001::/home/tempest:/bin/bash\n");
        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 84);
    }

    @Test
    void theCallerIsRefusedBeforeAnySourceIsRead() throws Exception {
        Files.delete(dir.resolve("etc/temper/ledger"));
        refused(act(1000, "1001", "reboot", "/usr/bin/systemctl", "reboot"), 84);
    }

    // ---- step 2: the sources -----------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"host-gates.rows,5", "terms,2"})
    void aFlippedByteOfAnInstalledInput_is83_beforeTheAct(String input, int offset) throws Exception {
        var file = dir.resolve("etc/temper/" + input);
        var bytes = Files.readAllBytes(file);

        bytes[offset] = (byte) (bytes[offset] == 'x' ? 'y' : 'x');
        Files.write(file, bytes);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        var result = asTemper("reboot", "/usr/bin/systemctl", "reboot");

        refused(result, 83);
        assertThat(result.err()).contains(input + " differs from the ledger's last line");
    }

    @Test
    void aFlippedByteOfTheLedgersMd5_is83_beforeTheAct() throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var text = Files.readString(file);
        var at = text.indexOf(' ', text.indexOf(' ') + 1) + 1;

        Files.writeString(file, text.substring(0, at) + (text.charAt(at) == '0' ? '1' : '0') + text.substring(at + 1));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 83);
    }

    @Test
    void anInputThatIsASymlink_is86_beforeTheAct() throws Exception {
        var file = dir.resolve("etc/temper/terms");
        var moved = dir.resolve("terms.real");

        Files.move(file, moved);
        Files.createSymbolicLink(file, moved);
        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 86);
    }

    @Test
    void anInputNotOwnedByRoot_is86_beforeTheAct() throws Exception {
        var config = """
                     {"self_pid": 4000, "owner": "other", "uid": 0, "sudo_uid": "1001", "exec": "record", "log": "%s", "systemd_run": "x", "selftest": null}""".formatted(log());
        var result = GateFixture.launch(List.of("python3", "-I", ACT_HARNESS.toString(), host.gate().toString(), dir.toString(), config,
                                                "reboot", "--", "/usr/bin/systemctl", "reboot"));

        refused(result, 86);
    }

    // ---- step 6: the condition, through the one evaluator ------------------------------------------------------------

    /// Step 5 runs before step 6: a row whose condition fails AND whose target is not what its act says is refused 85, the identity answer. The control
    /// (the target holds) is refused 82, so the condition does fail by itself.
    @Test
    void aFailingConditionOnAMismatchedTarget_is85_stepFiveBeforeStepSix() throws Exception {
        host.write("etc/temper/host-gates.rows",
                   ACT_ROWS + "\nid: residue-frag\nkind: reaching\nact: gate /usr/bin/systemctl restart temperd.service | target: the unit's `FragmentPath` = `/etc/systemd/system/other.service`\n")
            .installed();
        host.write("frag.temperd.service", "/etc/systemd/system/other.service\n");
        refused(asTemper("residue-frag", "/usr/bin/systemctl", "restart", "temperd.service"), 82);
        host.write("frag.temperd.service", "/etc/systemd/system/temperd.service\n");
        refused(asTemper("residue-frag", "/usr/bin/systemctl", "restart", "temperd.service"), 85);
    }

    @Test
    void aFailingCondition_is82_withNoExec_andTheResidueIsPrinted() throws Exception {
        var check = host.run("--check", "residue-row");
        var result = asTemper("residue-row", "/usr/bin/true");

        assertThat(check.rc()).as("the check form refuses the same state").isEqualTo(82);
        refused(result, 82);
        assertThat(result.out()).as("the same residue the check form prints").isEqualTo(check.out()).contains("residue: ");
    }

    @Test
    void aRowWithNoGateAct_is87_withNoExec() throws Exception {
        refused(asTemper("C1", "/usr/bin/systemd-run", "--user"), 87);
    }

    @Test
    void aRowWithNoCheckFormCondition_is83_evenForItsExactArgv() throws Exception {
        refused(asTemper("capped-row", "/usr/local/lib/temper-v2/gate/capped-row", "apply"), 83);
    }

    // ---- step 5: the target identity -----------------------------------------------------------------------------------

    @Test
    void aTargetThatMatches_execs_andOneThatDoesNot_is85() throws Exception {
        assertThat(asTemper("t-frag", "/usr/bin/systemctl", "restart", "temperd.service").rc()).isZero();
        assertThat(asTemper("t-frag", "/usr/bin/systemctl", "stop", "temperd.service").rc()).as("`the same` is the row's previous target").isZero();
        assertThat(execs()).hasSize(2);
        Files.delete(log());
        host.write("frag.temperd.service", "/home/temper/.config/systemd/user/temperd.service\n");
        refused(asTemper("t-frag", "/usr/bin/systemctl", "restart", "temperd.service"), 85);
        refused(asTemper("t-frag", "/usr/bin/systemctl", "stop", "temperd.service"), 85);
    }

    @Test
    void aUnitTheDaemonDoesNotKnow_is85() throws Exception {
        Files.delete(dir.resolve("frag.temperd.service"));
        refused(asTemper("t-frag", "/usr/bin/systemctl", "restart", "temperd.service"), 85);
    }

    @Test
    void anAbsentSystemctl_is83_andSaysAbsent_neverACrash() throws Exception {
        Files.delete(dir.resolve("systemctl"));
        var result = asTemper("t-frag", "/usr/bin/systemctl", "restart", "temperd.service");

        refused(result, 83);
        assertThat(result.err()).contains("systemctl absent").doesNotContain("Traceback");
    }

    @Test
    void aTargetNoReaderCanEvaluate_is85() throws Exception {
        refused(asTemper("t-prose", "/usr/bin/systemctl", "stop", "kiln.service"), 85);
    }

    @Test
    void aFragmentPathTargetOnAUserOrMachineArgv_is85_evenWhenTheSystemUnitIsAtThatPath() throws Exception {
        refused(asTemper("t-user", "/usr/bin/systemctl", "--user", "restart", "temperd.service"), 85);
        refused(asTemper("t-user", "/usr/bin/systemctl", "--machine=m", "restart", "temperd.service"), 85);
    }

    // ---- step 4 and 7: holes never match a dash token, a builtin is not built ------------------------------------------

    @Test
    void aHoleNeverMatchesATokenStartingWithADash_andARowsChoiceThatStartsWithOneIsAMalformedHole() throws Exception {
        host.write("etc/temper/host-gates.rows", ACT_ROWS + "\nid: h-dash\nkind: read\nact: gate /usr/bin/systemctl stop {unit:a.service|--now} | target: the host\n").installed();
        var result = asTemper("h-dash", "/usr/bin/systemctl", "stop", "a.service");

        refused(result, 83);
        assertThat(result.err()).contains("row h-dash has a malformed hole {unit:a.service|--now}");
    }

    @Test
    void aBuiltinActIsRefusedUsage_andNothingIsExecd() throws Exception {
        refused(asTemper("h-builtin", "@drop-ins", "apply"), 64);
    }

    // ---- step 4: the {bytes} bound -------------------------------------------------------------------------------------

    @Test
    void aBytesHoleAtTheBound_execs_andAboveIt_is81() throws Exception {
        assertThat(asTemper("h-bytes", "/usr/local/lib/temper-gate/alloc", "1074741824").rc()).isZero();
        Files.delete(log());
        refused(asTemper("h-bytes", "/usr/local/lib/temper-gate/alloc", "1074741825"), 81);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "01", "+5", "1_0", "\u0664", "1e3", "10000000000000", "x"})
    void aBytesHoleOfTheWrongType_is81(String bytes) throws Exception {
        refused(asTemper("h-bytes", "/usr/local/lib/temper-gate/alloc", bytes), 81);
    }

    /// B1+B2 merge invariant: the bound's margin is B1's DECIMAL and its slice name B1's ID, so a form the one grammar refuses is
    /// a bound no reader can read (83), never a number Python's `int` would take.
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            + 1073741824, | + 05,
            + 1073741824, | + +5,
            + 1073741824, | + 1_0,
            + 1073741824, | + 0x5,
            + 1073741824, | + \u0664,
            memory.max(user.slice) | memory.max(-user.slice)
            memory.max(user.slice) | memory.max(user slice)
            memory.max(user.slice) | memory.max(user/slice)
            """)
    void aBoundTheOneGrammarRefuses_is83(String good, String bad) throws Exception {
        host.write("etc/temper/host-gates.rows", ACT_ROWS.replace(good.trim(), bad.trim())).installed();
        refused(asTemper("h-bytes", "/usr/local/lib/temper-gate/alloc", "1"), 83);
    }

    /// The `{pid}` and `{start}` holes went with the Host reader (section 13.4 refactor): a row that names one has a malformed hole.
    @ParameterizedTest
    @ValueSource(strings = {"{pid}", "{start}"})
    void aHoleOfARemovedKind_is83(String hole) throws Exception {
        host.write("etc/temper/host-gates.rows",
                   ACT_ROWS + "\nid: h-removed\nkind: read\nact: gate /usr/local/lib/temper-gate/probe " + hole + " | target: the host\n")
            .installed();
        var result = asTemper("h-removed", "/usr/local/lib/temper-gate/probe", "4");

        refused(result, 83);
        assertThat(result.err()).contains("row h-removed has a malformed hole " + hole);
    }

    @Test
    void anUncappedSlice_is82() throws Exception {
        host.write("sys/fs/cgroup/user.slice/memory.max", "max\n");
        refused(asTemper("h-bytes", "/usr/local/lib/temper-gate/alloc", "1"), 82);
    }

    @Test
    void aSliceWithNoMemoryMax_is83() throws Exception {
        Files.delete(dir.resolve("sys/fs/cgroup/user.slice/memory.max"));
        refused(asTemper("h-bytes", "/usr/local/lib/temper-gate/alloc", "1"), 83);
    }

    @Test
    void aBytesRowWithNoBound_is83() throws Exception {
        refused(asTemper("h-nobound", "/usr/local/lib/temper-gate/alloc", "1"), 83);
    }

    // ---- step 7: the real exec ---------------------------------------------------------------------------------------

    @Test
    void theRealExecStartsFromADeterministicState() throws Exception {
        host.write("proc/1/limits", """
                                    Limit                     Soft Limit           Hard Limit           Units
                                    Max file size             1048576              1048576              bytes
                                    Max core file size        0                    0                    bytes
                                    Max file locks            unlimited            unlimited            locks
                                    Max realtime timeout      unlimited            unlimited            us
                                    """);
        var program = dir.resolve("fake-systemd-run");

        Files.writeString(program, """
                                   #!/usr/bin/env python3
                                   import os, resource, sys
                                   mask = os.umask(0); print("umask %03o" % mask)
                                   print("cwd " + os.getcwd())
                                   for a in sys.argv[1:]: print("arg " + a)
                                   for k, v in sorted(os.environ.items()):
                                       if k != "LC_CTYPE": print("env %s=%s" % (k, v))  # python itself adds LC_CTYPE under LANG=C
                                   print("fsize %d %d" % resource.getrlimit(resource.RLIMIT_FSIZE))
                                   print("core %d %d" % resource.getrlimit(resource.RLIMIT_CORE))
                                   print("fd9 " + str(os.path.exists("/proc/self/fd/9")))
                                   """);
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        var result = launch("real", 0, "1001", program.toString(), "reboot", "/usr/bin/systemctl", "reboot");

        assertThat(result.rc()).as(result.err()).isZero();
        assertThat(result.out().lines()).contains("umask 022", "cwd /", "arg --scope", "arg --unit=temper-gate-reboot-4000", "arg --",
                                                  "arg /usr/bin/systemctl", "arg reboot", "env LANG=C", "env PATH=/usr/sbin:/usr/bin",
                                                  "fsize 1048576 1048576", "core 0 0", "fd9 False");
        assertThat(result.out().lines().filter(l -> l.startsWith("env "))).hasSize(2);
    }

    @Test
    void anAbsentLimitsTable_is83_withNoExec() throws Exception {
        Files.delete(dir.resolve("proc/1/limits"));
        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 83);
    }

    @Test
    void thePid1LimitsTheExecIsGiven_areTheTableOfProcOneLimits() throws Exception {
        host.write("proc/1/limits", """
                                    Limit                     Soft Limit           Hard Limit           Units
                                    Max open files            1024                 524288               files
                                    Max cpu time              unlimited            unlimited            seconds
                                    Max file locks            unlimited            unlimited            locks
                                    """);
        assertThat(asTemper("reboot", "/usr/bin/systemctl", "reboot").rc()).isZero();
        assertThat(theOneExec().stream().filter(l -> l.startsWith("limit "))).containsExactly("limit RLIMIT_CPU -1 -1", "limit RLIMIT_NOFILE 1024 524288");
    }

    @Test
    void aMalformedLimitsTable_is83_withNoExec() throws Exception {
        host.write("proc/1/limits", "Limit Soft Hard Units\nMax open files lots 524288 files\n");
        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 83);
    }

    // ---- the ledger ----------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"cut-short", "whole-line-without-its-newline"})
    void aTornLedgerLastLine_is83_inBothForms(String kind) throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var whole = Files.readString(file);

        // a root append that stopped before its final newline: the previous well-formed line is intact
        Files.writeString(file, whole + (kind.equals("cut-short")
                                         ? "2026-12-04T00:00:00Z first-act"
                                         : whole.substring(0, whole.length() - 1)));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThat(host.run("--check", "reboot").rc()).as("check form").isEqualTo(83);
        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 83);
    }

    @Test
    void theActFormNeverWrites() throws Exception {
        var inputs = List.of("host-gates.rows", "terms", "ledger");
        var before = new ArrayList<byte[]>();
        var mtimes = new ArrayList<Object>();

        for (var i : inputs) {
            before.add(Files.readAllBytes(dir.resolve("etc/temper/" + i)));
            mtimes.add(Files.getLastModifiedTime(dir.resolve("etc/temper/" + i)));
        }

        assertThat(asTemper("reboot", "/usr/bin/systemctl", "reboot").rc()).isZero();
        assertThat(asTemper("reboot", "/usr/bin/systemctl", "poweroff").rc()).isEqualTo(81);
        assertThat(asTemper("reboot", "/usr/bin/systemctl").rc()).isEqualTo(81);

        for (int i = 0; i < inputs.size(); i++) {
            var file = dir.resolve("etc/temper/" + inputs.get(i));

            assertThat(Files.readAllBytes(file)).as(inputs.get(i)).isEqualTo(before.get(i));
            assertThat(Files.getLastModifiedTime(file)).as(inputs.get(i) + " mtime").isEqualTo(mtimes.get(i));
        }
    }

    static final Pattern WRITES = Pattern.compile("os\\.O_(WRONLY|RDWR|APPEND|CREAT|TRUNC)"
                                                  + "|\\bos\\.(write|truncate|ftruncate|rename|replace|unlink|remove|rmdir|mkdir|makedirs|chmod|chown|symlink|link|mkfifo)\\("
                                                  + "|(?<![\\w.])open\\([^)]*,\\s*['\"][^'\"]*[wax+]"
                                                  + "|\\.(write_text|write_bytes|touch|unlink|mkdir)\\("
                                                  + "|\\bshutil\\.(copy\\w*|move|rmtree|chown)\\(");

    @Test
    void theGateOpensNothingForWriting_soNoTwoActsCanInterleaveALedgerLine() throws Exception {
        var found = new ArrayList<String>();
        var lines = Files.readAllLines(GateFixture.GATE);

        for (int i = 0; i < lines.size(); i++) {
            if (WRITES.matcher(lines.get(i)).find()) found.add("line " + (i + 1) + ": " + lines.get(i).strip());
        }

        assertThat(found).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"open", "append", "rename", "unlink", "osopen"})
    void theWriteTrapEndsAnyWriteTheHarnessAttempts_soItIsAnInstrumentWithAControl(String kind) throws Exception {
        selftest = kind;
        var ledger = Files.readAllBytes(dir.resolve("etc/temper/ledger"));
        var result = asTemper("reboot", "/usr/bin/systemctl", "reboot");

        assertThat(result.rc()).as(kind + ": " + result.err()).isEqualTo(99);
        assertThat(result.err()).startsWith("WRITE-TRAP ");
        assertThat(execs()).isEmpty();
        assertThat(Files.readAllBytes(dir.resolve("etc/temper/ledger"))).as("the trap fired before the write").isEqualTo(ledger);
    }

    @Test
    void bothForms_passingAndRefused_openNothingForWritingAndRenameOrUnlinkNothing() throws Exception {
        var results = new ArrayList<GateFixture.Result>();

        results.add(host.run("--check", "reboot"));
        results.add(host.run("--check", "no-such-row"));
        results.add(asTemper("reboot", "/usr/bin/systemctl", "reboot"));
        results.add(asTemper("reboot", "/usr/bin/systemctl", "reboot", "--extra"));
        results.add(asTemper("no-such-row", "x"));
        results.add(act(1000, null, "reboot", "/usr/bin/systemctl", "reboot"));
        results.add(host.run("--check", "residue-row"));
        results.add(asTemper("residue-row", "/usr/bin/true"));

        assertThat(results.stream().map(GateFixture.Result::rc).toList()).containsExactly(0, 80, 0, 81, 80, 84, 82, 82);
        assertThat(results).allSatisfy(r -> assertThat(r.err()).doesNotContain("WRITE-TRAP"));
    }

    @Test
    void concurrentActsLeaveTheLedgerAndInputsUntouched() throws Exception {
        var ledger = Files.readAllBytes(dir.resolve("etc/temper/ledger"));
        var pool = Executors.newFixedThreadPool(8);

        try {
            var jobs = new ArrayList<Callable<Integer>>();

            for (int i = 0; i < 8; i++) {
                var n = i;

                jobs.add(() -> launch("record", 0, "1001", SYSTEMD_RUN, "h-num", "/usr/local/lib/temper-gate/probe", "" + (100 + n), "5").rc());
            }

            for (var f : pool.invokeAll(jobs)) assertThat(f.get()).isZero();
        } finally {
            pool.shutdownNow();
        }

        assertThat(Files.readAllBytes(dir.resolve("etc/temper/ledger"))).isEqualTo(ledger);
        assertThat(execs()).as("each act exec'd once, the record file whole").hasSize(8);
    }

    /// A hostile token at one act's hole is no refusal while another act of the row takes it as a literal: the 83 is for a value NO act takes.
    @Test
    void aTokenOneActTakesAsALiteral_isNotRefusedForAnotherActsHole() throws Exception {
        assertThat(asTemper("h-lit", "/usr/bin/tool", "--now").rc()).isZero();
        assertThat(theOneExec()).contains("argv --now");
        Files.delete(log());
        var result = asTemper("h-lit", "/usr/bin/tool", "-rf");

        refused(result, 83);
        assertThat(result.err()).contains("hole {cid}");
    }

    // ---- B2 (C-V2-LAYOUT-B, CTO C7 ruling): a program under the prefix that is not installed refuses 83, never a fallback ----------

    private Path provisionProgram() {
        return dir.resolve("usr/local/lib/temper-v2/provision/oomd-dropins");
    }

    private void installOomdDropins(String mode) throws IOException {
        installProgram(provisionProgram(), mode);
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "off"})
    void aProgramUnderThePrefix_thatIsInstalled_isExecd(String verb) throws Exception {
        installOomdDropins("rwxr-xr-x");

        assertThat(asTemper("h-prov", "/usr/local/lib/temper-v2/provision/oomd-dropins", verb).rc()).isZero();
        assertThat(theOneExec()).contains("argv /usr/local/lib/temper-v2/provision/oomd-dropins", "argv " + verb);
    }

    @ParameterizedTest
    @ValueSource(strings = {"on", "off"})
    void aProgramUnderThePrefix_thatIsNotInstalled_is83_namingIt_withNoExec(String verb) throws Exception {
        var result = asTemper("h-prov", "/usr/local/lib/temper-v2/provision/oomd-dropins", verb);

        refused(result, 83);
        assertThat(result.err()).contains("/usr/local/lib/temper-v2/provision/oomd-dropins").contains("unreadable");
    }

    /// C-V245-R1 F1/F2: a program is reached by the lib's one per-component no-follow walk, so every refusal of it is 83 (the leaf's own mode included).
    @Test
    void aProgramUnderThePrefix_thatIsGroupWritable_is83_withNoExec() throws Exception {
        installOomdDropins("rwxrwxr-x");

        refused(asTemper("h-prov", "/usr/local/lib/temper-v2/provision/oomd-dropins", "on"), 83);
    }

    private static final String PROVISION = "/usr/local/lib/temper-v2/provision/oomd-dropins";

    /// F1: a directory above the program that is group- or other-writable (the prefix itself, an inner directory) refuses 83; the control passes.
    @ParameterizedTest
    @ValueSource(strings = {"usr/local/lib/temper-v2/provision", "usr/local/lib/temper-v2", "usr/local"})
    void aProgramBehindAWritableDirectory_is83_withNoExec(String directory) throws Exception {
        installOomdDropins("rwxr-xr-x");
        assertThat(asTemper("h-prov", PROVISION, "on").rc()).as("the control: the same install, no writable directory").isZero();
        Files.delete(log());
        Files.setPosixFilePermissions(dir.resolve(directory), PosixFilePermissions.fromString("rwxrwxrwx"));

        refused(asTemper("h-prov", PROVISION, "on"), 83);
    }

    /// F1, the failure input: `provision/` a symlink to a 0777 directory that holds the program.
    @Test
    void aProgramBehindASymlinkedDirectory_is83_withNoExec() throws Exception {
        installOomdDropins("rwxr-xr-x");
        var real = dir.resolve("elsewhere");

        Files.move(provisionProgram().getParent(), real);
        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rwxrwxrwx"));
        Files.createSymbolicLink(dir.resolve("usr/local/lib/temper-v2/provision"), real);

        refused(asTemper("h-prov", PROVISION, "on"), 83);
    }

    /// F2: the program itself a symlink to an installed program is 83 (the same walk, no follow), not another code.
    @Test
    void aProgramThatIsASymlink_is83_withNoExec() throws Exception {
        installOomdDropins("rwxr-xr-x");
        var real = provisionProgram().resolveSibling("real-oomd-dropins");

        Files.move(provisionProgram(), real);
        Files.createSymbolicLink(provisionProgram(), real);

        refused(asTemper("h-prov", PROVISION, "on"), 83);
    }

    // ---- C-V245-R1 F4: the whole ledger is one total reader's, not its last line ------------------------------------------------

    /// F4: a bad MIDDLE line (the last one well formed) refuses 83 in the act form; a last line without its newline is 83 too (a pin, green before).
    @ParameterizedTest
    @ValueSource(strings = {"garbage", "", "2026-12-04T00:00:00Z first-act", "SEVEN", "UPPER", "DOUBLE"})
    void aBadMiddleLedgerLine_is83_inTheActForm(String defect) throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var good = Files.readString(file);
        var f = good.stripTrailing().split(" ");
        var bad = switch (defect) {
            case "SEVEN" -> good.stripTrailing() + " extra\n";
            case "UPPER" -> good.replace(f[2], f[2].toUpperCase());
            case "DOUBLE" -> good.replace(f[1] + " ", f[1] + "  ");
            default -> defect + "\n";
        };

        Files.writeString(file, good + bad + good);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 83);
    }

    @Test
    void aWellFormedLastLineWithoutItsNewline_is83_inTheActForm() throws Exception {
        var file = dir.resolve("etc/temper/ledger");
        var good = Files.readString(file);

        Files.writeString(file, good + good.stripTrailing());
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));

        refused(asTemper("reboot", "/usr/bin/systemctl", "reboot"), 83);
    }

    @ParameterizedTest
    @ValueSource(strings = {"apply", "ledger", "on off", "", "ON"})
    void anOomdDropinsVerbOutsideTheTemplate_is81_evenWhenInstalled(String verb) throws Exception {
        installOomdDropins("rwxr-xr-x");
        var argv = verb.isEmpty()
                   ? new String[] {"/usr/local/lib/temper-v2/provision/oomd-dropins"}
                   : Stream.concat(Stream.of("/usr/local/lib/temper-v2/provision/oomd-dropins"), Stream.of(verb.split(" "))).toArray(String[]::new);

        refused(asTemper("h-prov", argv), 81);
    }

    // ---- B2 (C-V2-LAYOUT-C): the two OOM-test rows' own act and bound lines, run through the gate -------------------------------------------------

    private static final String ALLOC = "/usr/local/lib/temper-v2/gate/lib/alloc";

    /// The act and bound lines of `login-cap-oom` / `system-cap-oom` as the live rows file holds them (so a row edit that moves the program or
    /// the bound is seen here), as two read-kind fixture rows.
    private static String liveAllocRows() {
        var live = GateData.read("host-gates.rows").split("\n\n");
        var out = new StringBuilder();

        for (var id : List.of("login-cap-oom", "system-cap-oom")) {
            var block = java.util.Arrays.stream(live).filter(b -> ("\n" + b).contains("\nid: " + id + "\n")).findFirst().orElseThrow();
            var lines = block.lines().filter(l -> l.startsWith("act: ") || l.startsWith("bound: ")).toList();

            out.append("\nid: alloc-").append(id).append("\nkind: read\n").append(String.join("\n", lines)).append("\n");
        }

        return out.toString();
    }

    private void installAllocHost(boolean programInstalled) throws IOException {
        host.write("etc/temper/host-gates.rows", ACT_ROWS + liveAllocRows()).installed();
        host.write("sys/fs/cgroup/system.slice/memory.max", "2000000\n");
        host.cgroup("/system.slice");
        if (programInstalled) {
            installProgram(dir.resolve("usr/local/lib/temper-v2/gate/lib/alloc"), "rwxr-xr-x");
        }
    }

    private static String[] allocArgv(String slice, String bytes) {
        return new String[] {"/usr/bin/systemd-run", "--wait", "--collect", "--uid=temper", "--slice=" + slice, ALLOC, bytes};
    }

    /// user.slice: memory.max 1000000 + 1 GiB; system.slice: 2000000 + 1 GiB (the fixture's caps).
    @ParameterizedTest
    @CsvSource({"alloc-login-cap-oom, user.slice, 1074741824, 1074741825", "alloc-system-cap-oom, system.slice, 1075741824, 1075741825"})
    void theAllocRows_exec_atTheBound_andAboveIt_is81(String row, String slice, String atBound, String above) throws Exception {
        installAllocHost(true);

        assertThat(asTemper(row, allocArgv(slice, atBound)).rc()).isZero();
        assertThat(theOneExec()).contains("argv " + ALLOC, "argv " + atBound);
        Files.delete(log());
        refused(asTemper(row, allocArgv(slice, above)), 81);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "../x", "1 2", "0", "x", "<NUL>"})
    void theAllocRows_refuse_aBytesValueThatIsNotACount(String bytes) throws Exception {
        installAllocHost(true);
        var result = asTemper("alloc-login-cap-oom", allocArgv("user.slice", bytes));

        assertThat(result.rc()).as(result.err()).isIn(81, 83);
        assertThat(execs()).isEmpty();
    }

    /// The program is a token inside the template (systemd-run's argument), not its first token: the installed check covers every token under the prefix.
    @Test
    void theAllocRows_withTheProgramNotInstalled_are83_namingIt_withNoExec() throws Exception {
        installAllocHost(false);
        var result = asTemper("alloc-login-cap-oom", allocArgv("user.slice", "1000"));

        refused(result, 83);
        assertThat(result.err()).contains(ALLOC).contains("unreadable");
    }

    // ---- B2 (C-V224-R1 item 3): a hole's value outside its class is 83 naming the hole; the class is one table -----------------

    /// One target per hole kind and position: (row, the argv with %V% at the hole under test, the hole's kind). `h-unit`'s hole is the choice kind `unit`.
    static Stream<Arguments> hostileHoleTargets() {
        var values = List.of("../x", "-rf", "a b", "<NUL>", "a/b", "x..y", "\ta", "-", "");
        var targets = List.of(Arguments.of("h-cid", "/usr/bin/docker -H unix:///var/run/docker.sock stop %V%", "cid"),
                              Arguments.of("h-sha", "/usr/local/lib/temper-gate/deploy %V%", "sha256"),
                              Arguments.of("h-num", "/usr/local/lib/temper-gate/probe %V% 1", "bytes"),
                              Arguments.of("h-num", "/usr/local/lib/temper-gate/probe 4 %V%", "bytes"),
                              Arguments.of("h-bytes", "/usr/local/lib/temper-gate/alloc %V%", "bytes"),
                              Arguments.of("h-ts", "/usr/local/lib/temper-gate/events --since %V% --until 2026-12-04T10:20:30Z", "ts"),
                              Arguments.of("h-unit", "/usr/bin/systemctl stop %V%", "unit"));

        return targets.stream().flatMap(t -> values.stream().map(v -> Arguments.of(t.get()[0], t.get()[1], t.get()[2], v)));
    }

    /// Failure inputs `<T>=../x`, `<T>=-rf`, `<T>="a b"` and a NUL, a "/" in a non-path class: refused 83 naming the hole, nothing exec'd.
    /// (No hole kind is a path class, so "a path outside its fixed root" has no object: a `{path}` hole is a malformed kind, GateHolesTest.)
    @ParameterizedTest
    @MethodSource("hostileHoleTargets")
    void aHoleValueOutsideItsClass_is83_namingTheHole_withNoExec(String row, String line, String kind, String value) throws Exception {
        var argv = Stream.of(line.split(" ")).map(t -> t.equals("%V%") ? value : t).toArray(String[]::new);
        var result = asTemper(row, argv);

        refused(result, 83);
        assertThat(result.err()).as(value).contains("hole {" + kind + "}");
    }

    /// The screen is for hole positions: a hostile token where the row has a literal is a plain mismatch (81), and a clean token of the
    /// wrong type stays 81 (aHoleOfTheWrongType_is81): the 83 is for a value no class could take.
    @Test
    void aHostileTokenAtALiteralPosition_isStill81() throws Exception {
        refused(asTemper("h-ts", "/usr/local/lib/temper-gate/events", "--since", "--until", "--until"), 81);
        refused(asTemper("h-cid", "/usr/bin/docker", "-rf", "unix:///var/run/docker.sock", "stop", CID), 81);
        refused(asTemper("h-cid", "/usr/bin/docker", "-H", "unix:///var/run/docker.sock", "stop", "xyz"), 81);
    }

    /// C-V2-LAYOUT (failure input: a gate installed outside the prefix -> 83, never a fallback): the act form from a copy of the gate
    /// that is not at `<prefix>/gate/temper-gate` refuses before any source is read; the same arguments from the install exec.
    @Test
    void aGateInstalledOutsideThePrefix_is83_withNoExec_inTheActForm() throws Exception {
        var elsewhere = dir.resolve("elsewhere");

        Files.createDirectories(elsewhere.resolve("lib"));
        Files.copy(GateFixture.GATE, elsewhere.resolve("temper-gate"));
        Files.copy(GateFixture.LEDGER_FORM, elsewhere.resolve("lib").resolve("ledger_form.py"));
        gateOverride = elsewhere.resolve("temper-gate");

        var result = asTemper("reboot", "/usr/bin/systemctl", "reboot");

        refused(result, 83);
        assertThat(result.err()).contains("not " + dir.resolve("opt/gate-tree/gate/temper-gate"));
    }
}

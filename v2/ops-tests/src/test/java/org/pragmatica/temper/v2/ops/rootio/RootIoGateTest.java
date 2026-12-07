package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// C-ROOT-IO condition 4: the gate over `ops/v2/provision`, `ops/v2/cutover` and `ops/v2/lib`. A root-run script reaches a host path
/// only through `ops/v2/lib/root-io`, keeps the rc of every root-io call, and reads nothing the one reader should (see [RootIoGate]).
///
/// The scripts it guards are not on main when this lands (they arrive from the provisioner and cutover lanes), so the real-tree test
/// scans what exists and the rows below feed the scanner ONE fixture per banned form (it must go RED, naming the kind) and a clean
/// fixture per allowed form (it must stay green). A gate that cannot go red proves nothing; a gate that is red on clean code is dropped.
class RootIoGateTest {
    private static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    private static final String HEAD = "#!/usr/bin/env bash\nset -euo pipefail\nROOT_IO=\"$HERE/../lib/root-io\"\n";

    private static List<String> bash(String body) {
        return RootIoGate.sites(HEAD + body + "\n", false);
    }

    private static List<String> bashNoPipefail(String body) {
        return RootIoGate.sites("#!/usr/bin/env bash\nset -eu\n" + body + "\n", false);
    }

    private static List<String> python(String body) {
        return RootIoGate.sites("#!/usr/bin/python3\nimport os\nROOT_IO = os.path.join(os.path.dirname(os.path.realpath(__file__)), 'root-io')\n" + body + "\n", true);
    }

    static Stream<Arguments> bannedBash() {
        return Stream.of(Arguments.of("echo x > /etc/f", "redirect to a file"),
                         Arguments.of("echo x >> /etc/f", "redirect to a file"),
                         Arguments.of("echo x >/etc/f", "redirect to a file"),
                         Arguments.of("cmd 2> /etc/err", "redirect to a file"),
                         Arguments.of("cmd &> /etc/f", "redirect to a file"),
                         Arguments.of("printf '%s' \"$x\" >\"$OUT\"", "redirect to a file"),
                         Arguments.of(": > /etc/f", "redirect to a file"),
                         Arguments.of("cat < /etc/f", "input redirect from a file"),
                         Arguments.of("while read -r l; do :; done < /etc/f", "input redirect from a file"),
                         Arguments.of("cat /etc/f", "direct read command cat"),
                         Arguments.of("x=$(cat /etc/f)", "direct read command cat"),
                         Arguments.of("x=\"$(cat /etc/f)\"", "direct read command cat"),
                         Arguments.of("grep -c a \"$F\"", "direct read command grep"),
                         Arguments.of("grep -v '^#' \"$LIST\" | head -1", "direct read command grep"),
                         Arguments.of("awk -F: -v u=\"$A\" '$1==u{print $6}' \"$R/etc/passwd\"", "direct read command awk"),
                         Arguments.of("sed -n 's/a/b/p' /etc/f", "direct read command sed"),
                         Arguments.of("head -1 /etc/f", "direct read command head"),
                         Arguments.of("ls /etc", "direct read command ls"),
                         Arguments.of("printf x | ls /etc", "direct read command ls"),
                         Arguments.of("find /etc -type f", "direct read command find"),
                         Arguments.of("stat /etc/f", "direct read command stat"),
                         Arguments.of("readlink /etc/f", "direct read command readlink"),
                         Arguments.of("[ -e /x ]", "file test"),
                         Arguments.of("[[ -d /x ]]", "file test"),
                         Arguments.of("test -f /x", "file test"),
                         Arguments.of("if [ ! -r /x ]; then :; fi", "file test"),
                         Arguments.of("[ \"$a\" = b ] && [ -L \"$p\" ]", "file test"),
                         Arguments.of("cp a b", "direct write command cp"),
                         Arguments.of("install -m 755 a b", "direct write command install"),
                         Arguments.of("mkdir -p /x", "direct write command mkdir"),
                         Arguments.of("mv \"$REC\" \"$REC.old\"", "direct write command mv"),
                         Arguments.of("printf x | tee /x", "direct write command tee"),
                         Arguments.of("touch /x", "direct write command touch"),
                         Arguments.of("ln -s a b", "direct write command ln"),
                         Arguments.of("chmod 600 /x", "direct write command chmod"),
                         Arguments.of("chown root /x", "direct write command chown"),
                         Arguments.of("dd if=a of=b", "direct write command dd"),
                         Arguments.of("sed -i s/a/b/ /x", "direct write command sed -i"),
                         Arguments.of("act g1 cp a b", "direct write command cp"),
                         Arguments.of("/usr/bin/install a b", "direct write command install"),
                         Arguments.of("getent passwd root", "host read outside host-read: getent"),
                         Arguments.of("dpkg-query -W x", "host read outside host-read: dpkg-query"),
                         Arguments.of("passwd -S aether", "host read outside host-read: passwd"),
                         Arguments.of("sc system show --no-pager u; systemctl show u", "host read outside host-read: systemctl"),
                         Arguments.of("set -- $(props system u | tr '|' ' ')", "set -- $(...)"),
                         Arguments.of("set -- `echo a b`", "set -- $(...)"),
                         Arguments.of("x=$(\"$ROOT_IO\" read f) || true", "rc dropped by || true"),
                         Arguments.of("\"$ROOT_IO\" write f || true", "rc dropped by || true"),
                         Arguments.of("x=\"$(\"$ROOT_IO\" read f)\" || true", "rc dropped by || true"),
                         Arguments.of("x=$(\"$ROOT_IO\" read f)", "root-io rc not captured in $(...)"),
                         Arguments.of("x=$(root-io read f)", "root-io rc not captured in $(...)"),
                         Arguments.of("local x=$(\"$ROOT_IO\" read f)", "rc masked by local x=$(...)"),
                         Arguments.of("export x=$(\"$ROOT_IO\" read f) || rc=$?", "rc masked by local x=$(...)"),
                         Arguments.of("x=$(\"$ROOT_IO\" read f) || rc=$?", "rc captured but never read"),
                         Arguments.of("x=$(\"$ROOT_IO\" read f) || rc=$?\necho done\necho \"$rcx $rc_other\"", "rc captured but never read"),
                         Arguments.of("echo \"$rc\"\n\"$ROOT_IO\" write f || rc=$?", "rc captured but never read"),
                         Arguments.of("root-io read /etc/x", "root-io found by PATH"),
                         Arguments.of("ROOT_IO=${ROOT_IO:-/usr/local/bin/root-io}", "ROOT_IO not derived from the script's own location"),
                         Arguments.of("ROOT_IO=/usr/local/lib/root-io", "ROOT_IO not derived from the script's own location"));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("bannedBash")
    void aBannedBashForm_isRed_andNamesItsKind(String form, String kind) {
        var sites = bash(form);

        assertThat(sites).as(form).isNotEmpty();
        assertThat(sites).as(form).anyMatch(s -> s.contains(": " + kind + ": "));
    }

    @Test
    void devNullThenPipe_isRedWithoutPipefail_andGreenWith() {
        var form = "f=$(foo 2>/dev/null | head -1) || rc=$?";

        assertThat(bashNoPipefail(form)).anyMatch(s -> s.contains("2>/dev/null | without pipefail"));
        assertThat(bash(form)).noneMatch(s -> s.contains("without pipefail"));
        assertThat(bashNoPipefail("foo 2>/dev/null || x=1")).as("|| is not a pipe").isEmpty();
        assertThat(bashNoPipefail("f=$(foo 2>/dev/null) || x=1")).isEmpty();
    }

    static Stream<String> cleanBash() {
        return Stream.of("\"$ROOT_IO\" read /etc/passwd --caller x || rc=$?; echo \"$rc\"",
                         "if \"$ROOT_IO\" read --exists /etc/x; then :; fi",
                         "x=$(\"$ROOT_IO\" read /etc/x) || rc=$?\n[ \"$rc\" -eq 0 ] || exit 1",
                         "x=$(\"$ROOT_IO\" read /etc/x) && echo ok",
                         "if x=$(\"$ROOT_IO\" read f); then :; fi",
                         "while x=$(\"$ROOT_IO\" read f); do :; done",
                         "printf '%s' \"$x\" | \"$ROOT_IO\" write /etc/x || rc=$?\nif (( rc )); then exit 1; fi",
                         "echo hi >&2",
                         "cmd 2>&1",
                         "cmd >/dev/null 2>&1",
                         "cmd 2>/dev/null",
                         "cmd > /dev/stderr",
                         "printf '%s\\n' \"$x\" | grep -c a",
                         "echo \"$x\" | awk '{print $1}'",
                         "echo \"$x\" | sed 's/a/b/' | sort -u",
                         "grep -q a <<< \"$x\"",
                         "echo \"a > b and cp x y\"",
                         "echo 'cp a b > c'",
                         "# cp a b > c",
                         "cmd # cp a b",
                         "for ((i = 0; i >= 0; i--)); do :; done",
                         "n=$((a > b))",
                         "diff <(echo a) <(echo b)",
                         "set -- \"$x\"",
                         "x=$(id -u)",
                         "[ \"$a\" = b ]",
                         "[ -z \"$x\" ] || [ -n \"$y\" ]",
                         "[ \"$n\" -eq 3 ]",
                         "systemctl stop foo",
                         "docker inspect c",
                         "usermod -L aether",
                         "mapfile -t a < <(\"$ROOT_IO\" read --list /etc)",
                         "[ \"$(\"$ROOT_IO\" read --exists /etc/x)\" ] || echo no",
                         "ROOT_IO=\"$(dirname \"$HERE\")/lib/root-io\"",
                         "ROOT_IO=\"$HERE/../lib/root-io\"",
                         "cat <<EOF\n> x\ncp a b\nEOF");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("cleanBash")
    void aCleanBashForm_isGreen(String form) {
        assertThat(bash(form)).as(form).isEmpty();
    }

    @Test
    void aHeredocBodyIsNotScanned_butTheLineThatOpensItIs() {
        assertThat(bash("cat > /etc/f <<EOF\ncp a b\nEOF")).hasSize(1).first().asString().contains("redirect to a file");
        assertThat(bash("cat <<'EOF'\ncp a b\nEOF\ncp c d")).hasSize(1).first().asString().contains("cp c d");
    }

    @Test
    void aContinuationLineIsJoined() {
        assertThat(bash("x=$(\"$ROOT_IO\" \\\n  read f)")).anyMatch(s -> s.contains("rc not captured"));
        assertThat(bash("cmd a \\\n  > /etc/f")).anyMatch(s -> s.contains("redirect to a file"));
    }

    static Stream<Arguments> bannedPython() {
        return Stream.of(Arguments.of("open(p)"),
                         Arguments.of("with open(p, 'w') as f:"),
                         Arguments.of("fd = os.open(p, os.O_RDONLY)"),
                         Arguments.of("os.makedirs(p)"),
                         Arguments.of("os.mkdir(p)"),
                         Arguments.of("os.rename(a, b)"),
                         Arguments.of("os.chmod(p, 0o755)"),
                         Arguments.of("os.write(fd, d)"),
                         Arguments.of("os.listdir(p)"),
                         Arguments.of("os.stat(p)"),
                         Arguments.of("os.readlink(p)"),
                         Arguments.of("os.path.exists(p)"),
                         Arguments.of("os.path.isdir(p)"),
                         Arguments.of("shutil.copy(a, b)"),
                         Arguments.of("from pathlib import Path"),
                         Arguments.of("import tempfile"),
                         Arguments.of("subprocess.run([\"cp\", a, b])"),
                         Arguments.of("subprocess.run(['getent', 'passwd', u])"),
                         Arguments.of("subprocess.run(['dpkg-query', '-W', p])"),
                         Arguments.of("os.system('cp a b')"),
                         Arguments.of("subprocess.run(cmd, shell=True)"),
                         Arguments.of("ROOT_IO = os.environ.get('ROOT_IO', '/usr/local/bin/root-io')"));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("bannedPython")
    void aBannedPythonForm_isRed(String form) {
        assertThat(python(form)).as(form).isNotEmpty();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"r = subprocess.run([ROOT_IO, '--caller', __file__, 'read', p], check=False)",
                            "x = os.path.join(a, b)",
                            "d = os.path.dirname(os.path.realpath(__file__))",
                            "v = os.environ.get('HOME')",
                            "# os.path.exists(x)",
                            "y = reopen(x)",
                            "y = self.open(x)",
                            "z = os.fdopen(fd)",
                            "r = subprocess.run(['systemctl', 'stop', u], check=False)",
                            "'''docstring with open(p) and cp'''",
                            "x = 1  # open(p)"})
    void aCleanPythonForm_isGreen(String form) {
        assertThat(python(form)).as(form).isEmpty();
    }

    @Test
    void aMultiLineDocstringIsNotScanned_andLineNumbersSurvive() {
        var sites = RootIoGate.sites("\"\"\"\nopen(p) here\n\"\"\"\nopen(q)\n", true);

        assertThat(sites).hasSize(1).first().asString().startsWith("4: ");
    }

    // ---- the real tree -------------------------------------------------------------------------------------------------------

    static Stream<String> directories() {
        return Stream.of("provision", "cutover", "lib");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("directories")
    void everyScriptOfTheRealTree_goesThroughRootIo(String directory) throws IOException {
        assertThat(RootIoGate.scanDirectory(OPS.resolve(directory), true)).as("ops/v2/" + directory + ": sites outside root-io").isEmpty();
    }

    @Test
    void theGateReachesTheRealRootIo_itIsTheExemptionThatKeepsItGreen() throws IOException {
        var rootIo = OPS.resolve("lib/root-io");

        assertThat(rootIo).as("root-io is in the tree the gate guards").exists();
        assertThat(RootIoGate.scanDirectory(OPS.resolve("lib"), false)).as("without the exemption the helper itself is red").isNotEmpty();
        assertThat(RootIoGate.scanDirectory(OPS.resolve("lib"), true)).isEmpty();
    }

    @Test
    void aScriptAddedToTheRealLibDirectory_isScanned(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var lib = Files.createDirectories(tmp.resolve("lib"));

        Files.writeString(lib.resolve("helper"), "#!/usr/bin/env bash\ncp a b\n");
        Files.writeString(lib.resolve("root-io"), "#!/usr/bin/python3\nopen(p)\n");
        Files.writeString(lib.resolve("v1-units"), "system cp a b > c\n");

        assertThat(RootIoGate.scanDirectory(lib, true)).hasSize(1).first().asString().contains("lib/helper: 2: direct write command cp");
    }

    // ---- fix round 1, item 6: the gate is evidence only over a non-empty, named file set; no failure-dropping form passes -----------

    private static final String LIST = "gate-scripts.txt";
    private static final String CLEAN = "#!/usr/bin/env bash\nset -euo pipefail\ntrue\n";
    private static final String CALLS_ROOT_IO = "#!/usr/bin/env bash\nset -euo pipefail\nROOT_IO=\"$HERE/../lib/root-io\"\ntrue\n";

    /// An ops tree whose gate list names `listed` and whose disk holds `onDisk` (each path relative to the tree, content CLEAN).
    private static Path opsTree(Path tmp, List<String> listed, String... onDisk) throws IOException {
        for (var directory : List.of("provision", "cutover", "lib")) {
            Files.createDirectories(tmp.resolve(directory));
        }
        for (var script : onDisk) {
            Files.writeString(tmp.resolve(script), CLEAN);
        }
        Files.writeString(tmp.resolve(LIST), "# scripts the gate scans\n" + String.join("\n", listed) + "\n");
        return tmp;
    }

    private static final List<String> LISTED = List.of("lib/root-io", "provision/temper-provision", "cutover/v1-stop");

    @Test
    void scanOps_withAnEmptyList_isRed_zeroFilesScanned(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        assertThat(RootIoGate.scanOps(opsTree(tmp, List.of(), "provision/temper-provision"))).as("an empty list scans nothing").isNotEmpty();
    }

    @Test
    void scanOps_withNoListFile_isRed(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var ops = opsTree(tmp, LISTED, "lib/root-io", "provision/temper-provision", "cutover/v1-stop");

        Files.delete(ops.resolve(LIST));
        assertThat(RootIoGate.scanOps(ops)).as("the list is data in the repo; without it the gate has no named file set").isNotEmpty();
    }

    @Test
    void scanOps_overAMissingTree_isRed(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        assertThat(RootIoGate.scanOps(tmp.resolve("renamed-away"))).as("neither the directories nor the list exist").isNotEmpty();
    }

    @Test
    void scanOps_whenAListedScriptIsMissingFromDisk_isRed_namingIt(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var ops = opsTree(tmp, LISTED, "lib/root-io", "provision/temper-provision");

        assertThat(RootIoGate.scanOps(ops)).anyMatch(s -> s.contains("cutover/v1-stop"));
    }

    @Test
    void scanOps_whenAScriptThatCallsRootIoIsNotListed_isRed_namingIt(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var ops = opsTree(tmp, LISTED, "lib/root-io", "provision/temper-provision", "cutover/v1-stop");

        Files.writeString(ops.resolve("cutover/newcomer"), CALLS_ROOT_IO);
        assertThat(RootIoGate.scanOps(ops)).as("the list cannot silently fall behind").anyMatch(s -> s.contains("cutover/newcomer"));
    }

    @Test
    void scanOps_whenAnUnlistedScriptDoesNotCallRootIo_isGreen(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var ops = opsTree(tmp, LISTED, "lib/root-io", "provision/temper-provision", "cutover/v1-stop");

        Files.writeString(ops.resolve("cutover/helper"), CLEAN);
        assertThat(RootIoGate.scanOps(ops)).isEmpty();
    }

    @Test
    void scanOps_overAListedAndPresentCleanSet_isGreen(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        assertThat(RootIoGate.scanOps(opsTree(tmp, LISTED, "lib/root-io", "provision/temper-provision", "cutover/v1-stop"))).isEmpty();
    }

    @Test
    void scanOps_overAListWhoseOnlyEntryIsTheExemptRootIo_isNoEvidence_neverGreen(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var findings = RootIoGate.scanOps(opsTree(tmp, List.of("lib/root-io"), "lib/root-io"));

        assertThat(findings).as("zero call sites scanned is not evidence").hasSize(1).first().asString().startsWith("NO-EVIDENCE");
    }

    @Test
    void scanOps_overAListedSetWithOneBannedForm_isRedOnThatLine(@org.junit.jupiter.api.io.TempDir Path tmp) throws IOException {
        var ops = opsTree(tmp, LISTED, "lib/root-io", "provision/temper-provision", "cutover/v1-stop");

        Files.writeString(ops.resolve("cutover/v1-stop"), "#!/usr/bin/env bash\ncp a b\n");
        assertThat(RootIoGate.scanOps(ops)).hasSize(1).first().asString().contains("cutover/v1-stop: 2: direct write command cp");
    }

    @Test
    void theRealGateList_isInTheRepo_namesRootIoTheProvisionerAndTheCutoverScripts_andTheRealTreeIsClean() throws IOException {
        var list = OPS.resolve(LIST);

        assertThat(list).as("ops/v2/" + LIST + ": the named file set the gate reads").exists();
        assertThat(Files.readAllLines(list)).as("the list names the helper itself, the provisioner and the three cutover scripts, the callers of root-io")
            .contains("lib/root-io", "provision/temper-provision", "cutover/cutover-lib.sh", "cutover/v1-stop", "cutover/temper-rollback");
        assertThat(RootIoGate.scanOps(OPS)).as("the real tree: every listed script is present and carries no banned form").isEmpty();
    }

    static Stream<String> failureDroppingForms() {
        return Stream.of("x=$(\"$ROOT_IO\" read f) || x=\"\"",
                         "x=$(\"$ROOT_IO\" read f) || x=default",
                         "x=$(\"$ROOT_IO\" read f) || x=0",
                         "x=\"$(\"$ROOT_IO\" read f)\" || x=''",
                         "x=$(\"$ROOT_IO\" read f) || x=$(echo none)",
                         "\"$ROOT_IO\" write f || ok=1",
                         "\"$ROOT_IO\" read --exists f || present=no",
                         "x=$(\"$ROOT_IO\" read f) || :",
                         "x=\"$(\"$ROOT_IO\" read f)\" || :  # tolerated",
                         "\"$ROOT_IO\" write f || :",
                         "\"$ROOT_IO\" write f ||:",
                         "\"$ROOT_IO\" write f ||true",
                         "\"$ROOT_IO\" write f || : ;");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("failureDroppingForms")
    void aRootIoFailureDroppedByAnAssignmentOrANoOp_isRed(String form) {
        assertThat(bash(form)).as(form).isNotEmpty();
    }

    static Stream<String> shifts() {
        return Stream.of("n=$((1<<3))", "n=$(( 1<<3 ))", "(( n = 1<<3 ))", "(( n = 1 << 3 ))", "echo $((x<<2))", "grep -q a <<< word", "cat <<< word");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("shifts")
    void anArithmeticShiftOrAHereString_isNotAHeredoc_theLinesAfterItAreStillScanned(String form) {
        var sites = bash(form + "\ncp a b\nmv c d");

        assertThat(sites).as(form).anyMatch(s -> s.contains(": direct write command cp: "));
        assertThat(sites).as(form).anyMatch(s -> s.contains(": direct write command mv: "));
    }
}

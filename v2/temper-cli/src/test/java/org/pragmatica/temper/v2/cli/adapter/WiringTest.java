package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.ReportFiles;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.Refusal;

import static org.assertj.core.api.Assertions.assertThat;

/// C-V2-KEY (#300): the controller url and key come from `$HOME/.config/temper/controller` (MARKED GUESS: the path and the
/// `url=` / `key=` lines), a regular 0600 file owned by the invoking uid, never from the environment. No file, no url: usage
/// (30); no key: auth (31). An unsafe file (group or world bits, not a regular file, a symlink, another owner): auth (31).
/// `TEMPER_URL` or `TEMPER_KEY` set: usage (30), naming the variable and never echoing its value. Every HOME is a temp dir.
class WiringTest {
    private static final String KEY = "s3cret-key-value";

    @TempDir
    Path home;

    private Map<String, String> homeOnly() {
        return Map.of("HOME", home.toString());
    }

    private static Refusal refusalOf(Result<Env> environment) {
        return environment.fold(cause -> (Refusal) cause, _ -> new Refusal(-1, "built"));
    }

    private Refusal refusalOf(Map<String, String> variables) {
        return refusalOf(Wiring.environment(variables::get));
    }

    @Test
    void environment_writesReportFilesToDisk() {
        var files = Wiring.environment(ControllerFiles.environment(home, "http://localhost:1", KEY)::get)
                          .map(env -> env.files())
                          .or(ReportFiles.NONE);

        assertThat(files).isEqualTo(DiskReportFiles.DISK);
    }

    @Test
    void noFile_isUsage_namingTheFile() {
        var refusal = refusalOf(homeOnly());

        assertThat(refusal.code()).isEqualTo(30);
        assertThat(refusal.message()).contains(ControllerFiles.fileIn(home).toString());
    }

    @Test
    void noHome_isUsage() {
        assertThat(refusalOf(Map.of()).code()).isEqualTo(30);
    }

    @Test
    void noUrl_isUsage() {
        ControllerFiles.write(home, "key=" + KEY + "\n", "rw-------");
        assertThat(refusalOf(homeOnly()).code()).isEqualTo(30);

        ControllerFiles.write(home, "url=  \nkey=" + KEY + "\n", "rw-------");
        assertThat(refusalOf(homeOnly()).code()).isEqualTo(30);
    }

    @Test
    void noKey_isAuth() {
        ControllerFiles.write(home, "url=http://localhost:1\n", "rw-------");
        assertThat(refusalOf(homeOnly()).code()).isEqualTo(31);

        ControllerFiles.write(home, "url=http://localhost:1\nkey=\n", "rw-------");
        assertThat(refusalOf(homeOnly()).code()).isEqualTo(31);
    }

    @Test
    void urlAndKey_inA0600File_buildTheEnvironment() {
        assertThat(Wiring.environment(ControllerFiles.environment(home, "http://localhost:1", KEY)::get).isSuccess()).isTrue();
    }

    /// The key may leave this machine only over https to the pinned certificate; the refusal is about the file, so usage (30).
    @Test
    void aRemoteUrl_needsHttpsAndAPin() {
        assertThat(linkRefusal("url=http://10.0.0.5:8443")).contains("https");
        assertThat(linkRefusal("url=https://10.0.0.5:8443")).contains("pin");
        assertThat(linkRefusal("url=https://10.0.0.5:8443\npin=AB:CD")).contains("64 lowercase hex");
        assertThat(linkRefusal("url=https://10.0.0.5:8443\npin=" + "a".repeat(64))).isEqualTo("built");
    }

    private String linkRefusal(String lines) {
        ControllerFiles.write(home, lines + "\nkey=" + KEY + "\n", "rw-------");

        var refusal = refusalOf(homeOnly());

        assertThat(refusal.code()).isIn(-1, 30);
        assertThat(refusal.message()).doesNotContain(KEY);

        return refusal.message();
    }

    @Test
    void mode0644_isRefusedAsAuth_andNeverReadsTheKey() {
        ControllerFiles.write(home, "url=http://localhost:1\nkey=" + KEY + "\n", "rw-r--r--");

        var refusal = refusalOf(homeOnly());

        assertThat(refusal.code()).isEqualTo(31);
        assertThat(refusal.message()).contains("mode 0644").contains("chmod 600").doesNotContain(KEY);
    }

    /// v302 F1: HttpRequest.Builder.header throws `invalid header value: "<the key>"` for a control character, uncaught, so the
    /// stack trace would print the key. A key is printable ASCII without spaces (every temper-keys key is 64 such characters).
    @Test
    void aKeyOutsidePrintableAscii_isRefusedAsAuth_andTheMessageNeverHoldsIt() {
        for (var bad : List.of(KEY + "\u0001", "s3cret\u007Fkey", "s3cret\tkey", "s3cret key", "s3cret\u00e9key")) {
            ControllerFiles.write(home, "url=http://localhost:1\nkey=" + bad + "\n", "rw-------");

            var refusal = refusalOf(homeOnly());

            assertThat(refusal.code()).as(bad).isEqualTo(31);
            assertThat(refusal.message()).as(bad).contains("printable ASCII").doesNotContain("s3cret");
        }
    }

    /// v302 N2: the two records that hold the key print it nowhere, so a stray string conversion cannot leak it.
    @Test
    void theRecordsHoldingTheKey_neverPrintIt() {
        assertThat(new ControllerFile(FakeController.link("http://localhost:1"), KEY).toString()).contains("http://localhost:1").doesNotContain(KEY);
        assertThat(ControllerClient.controllerClient(FakeController.link("http://localhost:1"), KEY, Duration.ofSeconds(1)).toString())
            .contains("http://localhost:1")
            .doesNotContain(KEY);
    }

    @Test
    void groupOrWorldBits_areRefusedAsAuth_namingTheMode() {
        for (var mode : List.of("rw-r-----", "rw--w----", "rw----r--", "rw-----w-", "rw-rw-rw-", "rw------x", "rw---x---")) {
            ControllerFiles.write(home, "url=http://localhost:1\nkey=" + KEY + "\n", mode);

            var refusal = refusalOf(homeOnly());

            assertThat(refusal.code()).as(mode).isEqualTo(31);
            assertThat(refusal.message()).as(mode).contains("group or world").doesNotContain(KEY);
        }
    }

    @Test
    void aSymlinkToASafeFile_isRefusedAsAuth() throws Exception {
        var real = ControllerFiles.write(home.resolve("elsewhere"), "url=http://localhost:1\nkey=" + KEY + "\n", "rw-------");
        var link = ControllerFiles.fileIn(home);

        Files.createDirectories(link.getParent());
        Files.createSymbolicLink(link, real);

        var refusal = refusalOf(homeOnly());

        assertThat(refusal.code()).isEqualTo(31);
        assertThat(refusal.message()).contains("not a regular file");
    }

    @Test
    void aDanglingSymlink_isRefusedAsAuth_notReadAsAbsent() throws Exception {
        var link = ControllerFiles.fileIn(home);

        Files.createDirectories(link.getParent());
        Files.createSymbolicLink(link, home.resolve("nowhere"));

        assertThat(refusalOf(homeOnly()).code()).isEqualTo(31);
    }

    @Test
    void aDirectory_isRefusedAsAuth() throws Exception {
        Files.createDirectories(ControllerFiles.fileIn(home));

        var refusal = refusalOf(homeOnly());

        assertThat(refusal.code()).isEqualTo(31);
        assertThat(refusal.message()).contains("not a regular file");
    }

    @Test
    void aFileOwnedByAnotherUid_isRefusedAsAuth() throws Exception {
        var file = ControllerFiles.write(home, "url=http://localhost:1\nkey=" + KEY + "\n", "rw-------");
        var owner = ((Number) Files.getAttribute(file, "unix:uid")).longValue();

        assertThat(Wiring.environment(homeOnly()::get, owner).isSuccess()).as("the owner's own uid").isTrue();

        var refusal = refusalOf(Wiring.environment(homeOnly()::get, owner + 1));

        assertThat(refusal.code()).isEqualTo(31);
        assertThat(refusal.message()).contains("owned by uid " + owner);
    }

    @Test
    void temperKeyInTheEnvironment_isRefusedAsUsage_namingIt_withoutItsValue_evenWithASafeFile() {
        var variables = new HashMap<>(ControllerFiles.environment(home, "http://localhost:1", KEY));

        variables.put("TEMPER_KEY", "leaked-value");

        var refusal = refusalOf(variables);

        assertThat(refusal.code()).isEqualTo(30);
        assertThat(refusal.message()).contains("TEMPER_KEY").doesNotContain("leaked-value");
    }

    @Test
    void temperUrlInTheEnvironment_isRefusedAsUsage_namingIt() {
        var variables = new HashMap<>(ControllerFiles.environment(home, "http://localhost:1", KEY));

        variables.put("TEMPER_URL", "http://localhost:2");

        var refusal = refusalOf(variables);

        assertThat(refusal.code()).isEqualTo(30);
        assertThat(refusal.message()).contains("TEMPER_URL");
    }

    @Test
    void aSetVariable_isRefusedEvenWhenEmpty_andWithNoFile() {
        assertThat(refusalOf(Map.of("HOME", home.toString(), "TEMPER_KEY", "")).message()).contains("TEMPER_KEY");
    }

    @Test
    void versionAndUsage_answerWithNoFile() {
        assertThat(Main.run(List.of("--version"), homeOnly()::get).code()).isZero();
        assertThat(Main.run(List.of("--version"), Map.<String, String>of()::get).code()).isZero();
        assertThat(Main.run(List.of(), homeOnly()::get).err()).contains("usage: temper");
        assertThat(Main.run(List.of(), homeOnly()::get).err()).as("what --exclusive costs").contains("--exclusive").contains("only on a host with no other job");
    }
}

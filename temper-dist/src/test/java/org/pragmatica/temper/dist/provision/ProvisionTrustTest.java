package org.pragmatica.temper.dist.provision;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;


/// S1 (fixlist-bb5-r1): a root-run script reads as trusted, or writes, only paths whose every component is a real directory that nobody
/// else can write, and acts on the canonical root. Behavioural: a planted link or a writable component is REFUSE with nothing written,
/// whatever mechanism the fix uses. [guess: the owner half of the invariant (a component owned by another uid) cannot be built in a fake root
/// without being root; it is a rehearsal-host check, listed in the facts.]
class ProvisionTrustTest {
    @TempDir
    Path work;

    static Stream<String> afterARun() {
        return Stream.of("link: ~temper/.ssh -> /usr/local/sbin", "link: /usr/local/lib/temper-gate", "link: /etc/temper", "link: /usr/local/sbin", "link: /home/temper",
                         "link: /etc/sudoers.d", "link: /etc/systemd/system", "writable: /usr/local/sbin", "writable: /usr/local/lib/temper-gate", "writable: /etc/temper",
                         "writable: ~temper/.ssh", "writable: /home/temper", "writable: /etc/sudoers.d");
    }

    private void breakIt(ProvisionFixture f, String input) throws Exception {
        switch (input) {
            case "link: ~temper/.ssh -> /usr/local/sbin" -> f.symlink("home/temper/.ssh", f.root.resolve("usr/local/sbin"));
            case "link: /usr/local/lib/temper-gate" -> f.moveAndLink("usr/local/lib/temper-gate");
            case "link: /etc/temper" -> f.moveAndLink("etc/temper");
            case "link: /usr/local/sbin" -> f.moveAndLink("usr/local/sbin");
            case "link: /home/temper" -> f.moveAndLink("home/temper");
            case "link: /etc/sudoers.d" -> f.moveAndLink("etc/sudoers.d");
            case "link: /etc/systemd/system" -> f.moveAndLink("etc/systemd/system");
            case "writable: /usr/local/sbin" -> f.chmod("usr/local/sbin", "rwxrwxrwx");
            case "writable: /usr/local/lib/temper-gate" -> f.chmod("usr/local/lib/temper-gate", "rwxrwxrwx");
            case "writable: /etc/temper" -> f.chmod("etc/temper", "rwxrwxr-x");
            case "writable: ~temper/.ssh" -> f.chmod("home/temper/.ssh", "rwxrwx---");
            case "writable: /home/temper" -> f.chmod("home/temper", "rwxrwxrwx");
            case "writable: /etc/sudoers.d" -> f.chmod("etc/sudoers.d", "rwxrwxrwx");
            default -> throw new IllegalArgumentException(input);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("afterARun")
    void aComponentThatTemperCouldHaveChangedIsRefusedOnARerunAndNothingIsWritten(String input) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        assertThat(f.live(ProvisionFixture.SCRIPT).rc()).as("the first run").isZero();
        breakIt(f, input);

        var before = f.snapshot();
        var traceBefore = f.traceText();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<S1 %s rc>> %s", input, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<S1 %s root unchanged>>", input).isEqualTo(before);
        assertThat(f.traceText()).as("<<S1 %s no tool called>>", input).isEqualTo(traceBefore);
    }

    static Stream<String> beforeTheFirstRun() {
        return Stream.of("a /home/temper that exists with no uid temper", "a /home/temper that is a link to /usr/local/sbin with no uid temper", "writable: /usr/local/sbin",
                         "writable: /etc", "link: /usr/local/sbin");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("beforeTheFirstRun")
    void aFreshHostWithAnUntrustedComponentIsRefusedBeforeAnyWrite(String input) throws Exception {
        var f = ProvisionScenarios.fresh(work);

        switch (input) {
            case "a /home/temper that exists with no uid temper" -> Files.createDirectories(f.root.resolve("home/temper"));
            case "a /home/temper that is a link to /usr/local/sbin with no uid temper" -> f.symlink("home/temper", f.root.resolve("usr/local/sbin"));
            case "writable: /usr/local/sbin" -> f.chmod("usr/local/sbin", "rwxrwxrwx");
            case "writable: /etc" -> f.chmod("etc", "rwxrwxrwx");
            case "link: /usr/local/sbin" -> f.moveAndLink("usr/local/sbin");
            default -> throw new IllegalArgumentException(input);
        }

        var before = f.snapshot();
        var r = f.live(ProvisionFixture.SCRIPT);

        assertThat(r.rc()).as("<<S1 %s rc>> %s", input, r.out()).isEqualTo(3);
        assertThat(f.snapshot()).as("<<S1 %s root unchanged>>", input).isEqualTo(before);
        assertThat(f.traceText()).as("<<S1 %s no tool called>>", input).isEmpty();
    }

    /// DRY on purpose: a root spelled as the real root must be refused before anything could be written, so the test cannot touch the host
    /// even against a script that does not refuse.
    @ParameterizedTest(name = "--root {0}")
    @ValueSource(strings = {"//", "/./", "/.//", "/../", "///"})
    void theRealRootInAnySpellingIsNotAFakeRoot(String spelling) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var r = f.provision(ProvisionFixture.SCRIPT, "--root", spelling);

        assertThat(r.rc()).as("<<S1 root %s rc>> %s", spelling, r.out()).isEqualTo(3);
        assertThat(r.out()).as("<<S1 root %s names the tools guard>>", spelling).contains("--tools");
    }

    static Stream<String> fakeRootSpellings() {
        return Stream.of("trailing /", "trailing //", "trailing /./", "work/./root", "work//root");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fakeRootSpellings")
    void aFakeRootInAnySpellingIsTheSameRoot(String spelling) throws Exception {
        var f = ProvisionScenarios.fresh(work);
        var root = f.root.toString();
        var spelled = switch (spelling) {
            case "trailing /" -> root + "/";
            case "trailing //" -> root + "//";
            case "trailing /./" -> root + "/./";
            case "work/./root" -> f.work + "/./root";
            case "work//root" -> f.work + "//root";
            default -> throw new IllegalArgumentException(spelling);
        };
        var r = f.provision(ProvisionFixture.SCRIPT, "--root", spelled, "--live", f.tip());

        assertThat(r.rc()).as("<<S1 fake root %s rc>> %s", spelling, r.out()).isZero();
        assertThat(Files.readString(f.root.resolve("etc/temper/ledger"))).as("the ledger is in the fake root").contains(" provision ");
    }

    /// The gate: no script that runs as root opens, writes, makes, copies or installs a path itself. Every such act goes through the shared helper,
    /// so the helper is the one place the trust check lives. Comments and docstrings are not code.
    static final List<Pattern> DIRECT = List.of(Pattern.compile("(?<![\\w.])open\\("), Pattern.compile("\\bos\\.(open|makedirs|mkdir|rename|replace|unlink|remove|rmdir|chmod|chown|fchmod|fchown|write|symlink|link|truncate|utime)\\("),
                                                Pattern.compile("\\bshutil\\."), Pattern.compile("ctx\\.run\\(\"(chown|chmod|cp|install|mkdir|mv|ln|rm|tee)\""));

    static List<String> directActs(String script) {
        var code = script.replaceAll("(?s)\"\"\".*?\"\"\"", "");
        var found = new ArrayList<String>();
        var n = 0;

        for (var line : code.split("\n", -1)) {
            n++;

            if (line.stripLeading().startsWith("#")) {
                continue;
            }

            for (var p : DIRECT) {
                if (p.matcher(line).find()) {
                    found.add(n + ": " + line.strip());
                }
            }
        }

        return found;
    }

    static List<Path> rootScripts() throws IOException {
        var scripts = new ArrayList<Path>(List.of(ProvisionFixture.SCRIPT));

        try (var s = Files.walk(ProvisionFixture.SCRIPT.getParent().getParent())) {
            s.filter(p -> p.getFileName().toString().equals("v1-stop") || p.getFileName().toString().equals("temper-rollback")).forEach(scripts::add);
        }

        return scripts;
    }

    @Test
    void noRootScriptActsOnAPathOutsideTheSharedHelper() throws Exception {
        for (var script : rootScripts()) {
            assertThat(directActs(Files.readString(script))).as("<<S1 gate %s>> direct open/write/mkdir/cp/install outside the helper", script.getFileName()).isEmpty();
        }
    }

    @Test
    void theGateGoesRedOnEveryKindOfDirectAct() {
        for (var bad : List.of("fd = os.open(p, os.O_WRONLY)", "with open(p, 'wb') as f:", "os.makedirs(d)", "os.rename(a, b)", "os.chmod(d, 0o755)", "os.unlink(a)", "shutil.copy(a, b)",
                               "    ctx.run(\"chown\", \"temper\", p)", "ctx.run(\"install\", a, b)", "ctx.run(\"cp\", a, b)")) {
            assertThat(directActs("def f():\n    " + bad + "\n")).as(bad).isNotEmpty();
        }
    }

    @Test
    void theGateIgnoresCommentsDocstringsAndTheHelperCalls() {
        var text = "\"\"\"open(x) and os.chmod(y) in a docstring\"\"\"\n# os.makedirs(z)\ndef f():\n    trust.write_file(p, data, 0o644)\n    ctx.run(\"visudo\", a)\n";

        assertThat(directActs(text)).isEmpty();
    }
}

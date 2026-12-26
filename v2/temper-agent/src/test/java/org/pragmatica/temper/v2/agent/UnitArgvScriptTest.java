package org.pragmatica.temper.v2.agent;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.JobKind;
import org.pragmatica.temper.v2.protocol.spec.NetMode;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.UnitFixture.GIB;
import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;

/// #550: the vector of a `script` ticket. `--script` says the words after `--` are the file and its argv, not Maven's; each of them reaches the script unchanged, so every `$` is written `$$`:
/// systemd replaces `$NAME` and `${NAME}` in a unit's command and turns `$$` into `$` (read on systemd 255), and leaves `$(x)`, `;`, `*`, `%n` and quotes as they are.
class UnitArgvScriptTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static List<String> vector(JobKind kind, String... args) {
        var mutants = kind == JobKind.MUTATE ? List.of("M1") : List.<String>of();
        var spec = Spec.spec("pragmaticalabs/temper", SHA, kind, List.of(args), List.of(), List.of(), Option.some(2), 1, false, mutants, false, NetMode.HOST, Option.some(600), Option.none())
                       .unwrap();
        var argv = UnitArgv.unitArgv(UID, SCRIPT).unwrap().withLayout(UnitArgv.Layout.layout("/home/temper/.temper/ws", "/home/temper/.temper/mirror", "/home/temper/.temper/out", "/home/temper/.temper/jobs"));

        return argv.start(TicketId.fromWire("t00000000001"), 2 * GIB, spec, Option.none()).unwrap();
    }

    private static List<String> phase(List<String> vector) {
        return vector.subList(vector.indexOf(SCRIPT) + 1, vector.indexOf("--"));
    }

    private static List<String> command(List<String> vector) {
        return vector.subList(vector.indexOf("--") + 1, vector.size());
    }

    @Test
    void aScriptIsNamedByItsFlag_beforeTheSeparator_andNoOtherKindCarriesIt() {
        assertThat(phase(vector(JobKind.SCRIPT, "ci/run.sh", "one"))).containsOnlyOnce("--script");
        assertThat(vector(JobKind.BUILD, "verify")).doesNotContain("--script");
        assertThat(vector(JobKind.EXEC, "verify")).doesNotContain("--script");
        assertThat(vector(JobKind.MUTATE, "verify")).doesNotContain("--script");
    }

    @Test
    void everyDollarOfThePathAndTheArgumentsIsDoubled() {
        var sent = command(vector(JobKind.SCRIPT, "ci/$run.sh", "$HOME", "${HOME}", "a$b$c", "$$", "$(id)", "plain"));

        assertThat(sent).containsExactly("ci/$$run.sh", "$$HOME", "$${HOME}", "a$$b$$c", "$$$$", "$$(id)", "plain");
    }

    @Test
    void whatSystemdLeavesAloneIsSentAsItIs() {
        var words = new String[]{"ci/run.sh", "a;b", "*", "%n", "it's", "\"q\"", "-pl", "--script", "--"};

        assertThat(command(vector(JobKind.SCRIPT, words))).containsExactly(words);
    }

    @Test
    void aScriptCarriesNoMavenStep() {
        var vector = vector(JobKind.SCRIPT, "ci/run.sh", "test", "-pl", "core");

        assertThat(vector).doesNotContain("--pom-arg", "--bootstrap", "--mutate-budget", "--mutate-under");
        assertThat(vector).as("no MAVEN_ARGS is made from the script's arguments").contains("--setenv=MAVEN_ARGS=");
    }

    @Test
    void theArgumentsOfEveryOtherKindAreSentAsBefore() {
        assertThat(command(vector(JobKind.BUILD, "verify", "-Dx=$HOME"))).containsExactly("verify", "-Dx=$HOME");
        assertThat(command(vector(JobKind.EXEC, "verify", "-Dx=$HOME"))).containsExactly("verify", "-Dx=$HOME");
        assertThat(command(vector(JobKind.MUTATE, "verify", "-Dx=$HOME"))).containsExactly("verify", "-Dx=$HOME");
    }

    private static List<String> selecting(JobKind kind, List<String> tests, String... args) {
        var spec = Spec.spec("pragmaticalabs/temper", SHA, kind, List.of(args), tests, List.of(), Option.some(2), 1, false, List.of(), false, NetMode.HOST, Option.some(600), Option.none())
                       .unwrap();
        var argv = UnitArgv.unitArgv(UID, SCRIPT).unwrap().withLayout(UnitArgv.Layout.layout("/home/temper/.temper/ws", "/home/temper/.temper/mirror", "/home/temper/.temper/out", "/home/temper/.temper/jobs"));

        return argv.start(TicketId.fromWire("t00000000001"), 2 * GIB, spec, Option.none()).unwrap();
    }

    @Test
    void testcasesAreRequiredOfATestsSelectionWhosePhaseRunsTests() {
        assertThat(phase(selecting(JobKind.BUILD, List.of("ATest"), "verify"))).contains("--require-testcases");
        assertThat(phase(selecting(JobKind.EXEC, List.of("ATest"), "test"))).contains("--require-testcases");
        assertThat(selecting(JobKind.BUILD, List.of(), "verify")).doesNotContain("--require-testcases");
        assertThat(selecting(JobKind.BUILD, List.of("ATest"), "compile")).doesNotContain("--require-testcases");
        assertThat(selecting(JobKind.BUILD, List.of("ATest"), "verify", "-DskipTests")).doesNotContain("--require-testcases");
        assertThat(selecting(JobKind.BUILD, List.of("ATest"), "verify", "-Dmaven.test.skip=true")).doesNotContain("--require-testcases");
        assertThat(phase(selecting(JobKind.BUILD, List.of("ATest"), "verify", "-DskipTests=false"))).contains("--require-testcases");
    }
}

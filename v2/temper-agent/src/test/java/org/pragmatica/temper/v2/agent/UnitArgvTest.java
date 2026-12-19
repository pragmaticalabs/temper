package org.pragmatica.temper.v2.agent;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.ToolchainFile;
import org.pragmatica.temper.v2.agent.unit.UnitArgv;
import org.pragmatica.temper.v2.agent.unit.UnitError;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.pragmatica.temper.v2.agent.UnitFixture.GIB;
import static org.pragmatica.temper.v2.agent.UnitFixture.causeOf;
import static org.pragmatica.temper.v2.agent.UnitFixture.messageOf;
import static org.pragmatica.temper.v2.agent.UnitFixture.SCRIPT;
import static org.pragmatica.temper.v2.agent.UnitFixture.UID;

/// LEVEL A confinement of the job unit (design AD5, D:780-790): the argument vector the agent hands `systemd-run`. Each test
/// reads the vector over every kind x exclusive x net x run-deadline combination, so a line that holds for one kind only fails.
class UnitArgvTest {
    private static UnitArgv argv() {
        return UnitArgv.unitArgv(UID, SCRIPT).unwrap();
    }

    private static List<String> started(UnitFixture.Shape shape, long budget) {
        return UnitFixture.vector(argv(), UnitFixture.offer(shape, budget)).unwrap();
    }

    /// The values that follow a `-p`: the unit's properties, in order.
    private static List<String> properties(List<String> argv) {
        var found = new ArrayList<String>();

        for (var index = 0; index < argv.size() - 1; index++) {
            if (argv.get(index).equals("-p")) {
                found.add(argv.get(index + 1));
            }
        }
        return found;
    }

    private static List<String> tokensNaming(List<String> argv, String text) {
        return argv.stream().filter(token -> token.contains(text)).toList();
    }

    // ---- A1: MemoryMax is the budget, no swap, the user manager's slice

    @Test
    void memoryMaxIsTheBudgetInWholeGibibytesForEveryCombination() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(properties(started(shape, 3 * GIB))).as(shape.toString()).contains("MemoryMax=3G");
        }
    }

    @Test
    void aBudgetThatIsNotWholeGibibytesIsWrittenInExactBytes() {
        assertThat(properties(started(UnitFixture.shapes().getFirst(), 3 * GIB + 1))).contains("MemoryMax=" + (3 * GIB + 1));
    }

    @Test
    void thereIsExactlyOneMemoryMaxAndItIsNeverInfinity() {
        for (var shape : UnitFixture.shapes()) {
            var named = tokensNaming(started(shape, 2 * GIB), "MemoryMax");

            assertThat(named).as(shape.toString()).hasSize(1);
            assertThat(named.getFirst()).doesNotContain("infinity");
        }
    }

    @Test
    void memorySwapMaxIsZeroForEveryCombination() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(properties(started(shape, 2 * GIB))).as(shape.toString()).contains("MemorySwapMax=0");
        }
    }

    @Test
    void noSliceIsNamedAndTheUnitRunsInTheUserManager() {
        for (var shape : UnitFixture.shapes()) {
            var argv = started(shape, 2 * GIB);

            assertThat(argv).as(shape.toString()).contains("--user").doesNotContain("--system");
            assertThat(tokensNaming(argv, "Slice")).as(shape.toString()).isEmpty();
            assertThat(tokensNaming(argv, "--slice")).as(shape.toString()).isEmpty();
        }
    }

    @Test
    void aBudgetOfZeroOrLessIsRefusedAndNoVectorIsMade() {
        for (var budget : new long[] {0, -1, Long.MIN_VALUE}) {
            var result = UnitFixture.vector(argv(), UnitFixture.offer(UnitFixture.shapes().getFirst(), budget));

            assertThat(result.isFailure()).as("budget " + budget).isTrue();
            assertThat(messageOf(result)).contains("budget");
        }
    }

    @Test
    void aSpecWithNoRunDeadlineIsRefusedAndNoVectorIsMade() {
        for (var kind : List.of("build", "mutate", "exec")) {
            var result = UnitFixture.vector(argv(), UnitFixture.withoutRunDeadline(kind, 2 * GIB));

            assertThat(result.isFailure()).as(kind).isTrue();
            assertThat(messageOf(result)).contains("run deadline");
        }
    }

    // ---- A2: Delegate=yes on a mutate job only

    @Test
    void aMutateUnitCarriesExactlyOneDelegateYes() {
        for (var shape : UnitFixture.shapes().stream().filter(s -> s.kind().equals("mutate")).toList()) {
            var argv = started(shape, 2 * GIB);

            assertThat(tokensNaming(argv, "Delegate")).as(shape.toString()).containsExactly("Delegate=yes");
            assertThat(properties(argv)).as(shape.toString()).contains("Delegate=yes");
        }
    }

    @Test
    void aBuildAndAnExecUnitNeverCarryDelegate() {
        for (var shape : UnitFixture.shapes().stream().filter(s -> !s.kind().equals("mutate")).toList()) {
            assertThat(tokensNaming(started(shape, 2 * GIB), "Delegate")).as(shape.toString()).isEmpty();
        }
    }

    // ---- A3: DOCKER_HOST at the rootless socket in every unit

    @Test
    void everyUnitCarriesOneDockerHostAtTheRootlessSocketOfTheUid() {
        for (var shape : UnitFixture.shapes()) {
            var named = tokensNaming(started(shape, 2 * GIB), "DOCKER_HOST");

            assertThat(named).as(shape.toString()).containsExactly("--setenv=DOCKER_HOST=unix:///run/user/" + UID + "/docker.sock");
        }
    }

    // ---- #471: each job has its own temp dir under the agent's state dir, outside the workspace

    private static final String JOB_TEMP = "/home/temper/.temper/jobs/t00000000001/tmp";

    private static List<String> startedInWorkspace(UnitFixture.Shape shape) {
        var layout = UnitArgv.Layout.layout("/home/temper/.temper/ws", "/home/temper/.temper/mirror", "/home/temper/.temper/out", "/home/temper/.temper/jobs");

        return UnitFixture.vector(argv().withLayout(layout), UnitFixture.offer(shape, 2 * GIB)).unwrap();
    }

    @Test
    void everyUnitWithALayoutCarriesItsOwnTmpdirOutsideTheWorkspace() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(tokensNaming(startedInWorkspace(shape), "TMPDIR")).as(shape.toString()).containsExactly("--setenv=TMPDIR=" + JOB_TEMP);
        }
    }

    private static final List<String> JVM_OPTION_VARIABLES = List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");

    private static List<String> startedWithToolchain(UnitFixture.Shape shape) {
        var layout = UnitArgv.Layout.layout("/home/temper/.temper/ws", "/home/temper/.temper/mirror", "/home/temper/.temper/out", "/home/temper/.temper/jobs");

        return UnitFixture.vector(argv().withLayout(layout).withToolchain(ToolchainFile.ENVIRONMENT), UnitFixture.offer(shape, 2 * GIB)).unwrap();
    }

    /// C-T496: a JVM prints "Picked up <variable>: ..." on stderr when one of these is set, which breaks every product test that reads a forked JVM's merged output.
    @Test
    void noUnitCarriesAJvmOptionVariable_withOrWithoutALayoutAndWithAToolchain() {
        for (var shape : UnitFixture.shapes()) {
            for (var vector : List.of(started(shape, 2 * GIB), startedInWorkspace(shape), startedWithToolchain(shape))) {
                for (var variable : JVM_OPTION_VARIABLES) {
                    assertThat(vector).as(shape + " " + variable).noneMatch(token -> token.startsWith("--setenv=" + variable + "="));
                }
            }
        }
    }

    @Test
    void homeIsLeftAlone() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(startedInWorkspace(shape)).as(shape.toString()).noneMatch(token -> token.startsWith("--setenv=HOME=") || token.contains("user.home"));
        }
    }

    @Test
    void theJobsDirIsTheOneTheLayoutNames() {
        var layout = UnitArgv.Layout.layout("/s/ws", "/s/mirror", "/s/out", "/s/jobs");

        assertThat(layout.jobs()).isEqualTo("/s/jobs");
    }

    @Test
    void theJobEnvironmentIsTheTempDirOnly_soTwoJobsShareNoValue() {
        assertThat(UnitArgv.jobEnvironment("/j/a/tmp")).hasSize(1).doesNotContainAnyElementsOf(UnitArgv.jobEnvironment("/j/b/tmp"));
    }

    @Test
    void aVectorWithoutALayoutStatesNoTmpdir() {
        for (var shape : UnitFixture.shapes()) {
            var vector = started(shape, 2 * GIB);

            assertThat(tokensNaming(vector, "TMPDIR")).as(shape.toString()).isEmpty();
        }
    }

    @Test
    void theSystemDockerSocketIsNamedByNoUnit() {
        for (var shape : UnitFixture.shapes()) {
            assertThat(tokensNaming(started(shape, 2 * GIB), "/var/run/docker.sock")).as(shape.toString()).isEmpty();
        }
    }

    @Test
    void aUidThatIsNotDigitsIsRefusedSoDockerHostNeverNamesNoSocket() {
        for (var uid : List.of("", "temper", "1000x", "-1", "10 00", "../0")) {
            var result = UnitArgv.unitArgv(uid, SCRIPT);

            assertThat(result.isFailure()).as("uid '" + uid + "'").isTrue();
            assertThat(causeOf(result)).as("uid '" + uid + "'").isInstanceOf(UnitError.NotAUid.class);
        }
    }

    @Test
    void mavenArgumentsThatLookLikeASetenvStayInsideTheOneMavenArgsToken() {
        var shape = new UnitFixture.Shape("build", false, "host", Option.some(600));
        var hostile = "-Dx=--setenv=DOCKER_HOST=unix:///var/run/docker.sock";
        var argv = UnitFixture.vector(argv(), UnitFixture.offer("t00000000001", shape, 2 * GIB, List.of("verify", hostile))).unwrap();

        assertThat(tokensNaming(argv, "DOCKER_HOST")).hasSize(2);
        assertThat(argv).contains("--setenv=MAVEN_ARGS=verify " + hostile);
        assertThat(argv.stream().filter(token -> token.startsWith("--setenv=DOCKER_HOST=")).toList())
            .containsExactly("--setenv=DOCKER_HOST=unix:///run/user/" + UID + "/docker.sock");
    }

    // ---- the rest of the vector

    @Test
    void theRestOfTheVectorIsPinned() {
        var argv = started(new UnitFixture.Shape("build", false, "host", Option.some(900)), 2 * GIB);

        assertThat(argv.subList(0, 3)).containsExactly("systemd-run", "--user", "--unit=temper-job-t00000000001");
        assertThat(properties(argv)).containsExactlyInAnyOrder("MemoryMax=2G",
                                                                 "MemorySwapMax=0",
                                                                 "OOMScoreAdjust=-800",
                                                                 "RuntimeMaxSec=900",
                                                                 "KillMode=control-group",
                                                                 "TimeoutStopSec=30",
                                                                 "RemainAfterExit=yes",
                                                                 "CollectMode=inactive");
        assertThat(argv).contains("--setenv=MAVEN_ARGS=verify", "--setenv=TEMPER_TICKET=t00000000001");
        assertThat(argv.getLast()).isEqualTo(SCRIPT);
    }

    /// A job starts in the workspace made for its ticket (A4): `WorkingDirectory=<root>/<id>`; a vector built without a workspace root states none.
    @Test
    void aVectorWithWorkspacesStartsTheUnitInTheWorkspaceOfItsTicket() {
        var offer = UnitFixture.offer("build", 2 * GIB);

        assertThat(UnitFixture.vector(argv().withLayout(UnitArgv.Layout.layout("/home/temper/.temper/ws", "/home/temper/.temper/mirror", "/home/temper/.temper/out", "/home/temper/.temper/jobs")), offer).unwrap()).contains("WorkingDirectory=/home/temper/.temper/ws/t00000000001");
        assertThat(UnitFixture.vector(argv(), offer).unwrap()).noneMatch(part -> part.startsWith("WorkingDirectory="));
    }

    @Test
    void noWayInBuildsAVectorWithoutTheUidAndPathChecks() {
        assertThatThrownBy(() -> new UnitArgv("", SCRIPT, Option.none(), List.of())).hasMessageContaining("Not a numeric uid");
        assertThatThrownBy(() -> new UnitArgv("1001x", SCRIPT, Option.none(), List.of())).hasMessageContaining("Not a numeric uid");
        assertThatThrownBy(() -> new UnitArgv(UID, "job.sh", Option.none(), List.of())).hasMessageContaining("Not an absolute");
        assertThatThrownBy(() -> new UnitArgv(UID, "/a/../../x", Option.none(), List.of())).hasMessageContaining("Not an absolute");
        assertThat(new UnitArgv(UID, SCRIPT, Option.none(), List.of())).isEqualTo(argv());
    }

    @Test
    void aJobScriptWithDotSegmentsDoubleSlashesOrATrailingSlashIsRefused() {
        for (var path : List.of("/a/../../x", "/..", "/a/./b", "/a//b", "/a/b/", "/a/../b")) {
            var result = UnitArgv.unitArgv(UID, path);

            assertThat(causeOf(result)).as(path).isInstanceOf(UnitError.NotAJobScript.class);
        }
    }

    @Test
    void aJobScriptThatIsNotAnAbsolutePathIsRefused() {
        var result = UnitArgv.unitArgv(UID, "job.sh");

        assertThat(result.isFailure()).isTrue();
        assertThat(causeOf(result)).isInstanceOf(UnitError.NotAJobScript.class);
    }
}

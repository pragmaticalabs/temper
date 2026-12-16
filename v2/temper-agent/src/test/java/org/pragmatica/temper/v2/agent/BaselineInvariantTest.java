package org.pragmatica.temper.v2.agent;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.window.Counter;
import org.pragmatica.temper.v2.agent.window.ComparisonCgroups.Picked;
import org.pragmatica.temper.v2.agent.window.DockerMark;
import org.pragmatica.temper.v2.agent.window.EventCounts;
import org.pragmatica.temper.v2.agent.window.WindowSample;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.record.Exit;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;


/// C-V2-TIERS F1 (CTO invariant): a window verdict is computed only from a baseline in which every primitive is present and a
/// non-negative integer that fits its type, and each delta has `end >= start`; anything else is a typed failure, never a verdict.
/// The enforcer is the type: the baseline records refuse a negative counter at construction, and `grant.json` is read with a
/// missing creator property failing, so a corrupt but parseable file cannot read as a zero or a negative baseline.
class BaselineInvariantTest {
    private static final JsonMapper MAPPER = ProtocolJson.mapper();
    private static final Exit FAILED = Exit.Exited.exited(1);
    private static final String JOB = "temper.slice/temper-job-7.service";
    private static final String ENTER = "Thu 2026-12-03 09:00:00 UTC";

    private static Map<String, Object> map(Object... pairs) {
        var map = new LinkedHashMap<String, Object>();

        for (int index = 0; index < pairs.length; index += 2) {
            map.put((String) pairs[index], pairs[index + 1]);
        }
        return map;
    }

    private static Map<String, Object> parent(Map<String, Object> grant, String path) {
        var node = grant;
        var parts = path.split("/");

        for (int index = 0; index < parts.length - 1; index++) {
            node = (Map<String, Object>) node.get(parts[index]);
        }
        return node;
    }

    private static String leaf(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static Map<String, Object> grant() {
        var docker = map("oom_kill", 5, "restarts", 3, "active_enter", ENTER);
        var beside = map("c1", map("oom_kill", 7, "oom", 1));
        var roots = map("user.slice", map("oom_kill", 4, "oom", 0));
        var baseline = map("at", "2026-12-03T10:00:00Z", "vmstat", 10, "roots", roots, "queue_oom_local", 2, "docker", docker, "beside", beside);

        return map("epoch", 1, "answer_seq", 2, "b", 100, "baseline", baseline);
    }

    private static String text(Map<String, Object> grant) {
        return MAPPER.writeAsString(grant).unwrap();
    }

    private static String with(String path, Object value) {
        var grant = grant();

        parent(grant, path).put(leaf(path), value);
        return text(grant);
    }

    private static String without(String path) {
        var grant = grant();

        parent(grant, path).remove(leaf(path));
        return text(grant);
    }

    private static String message(Result<?> result) {
        return result.fold(cause -> cause.message(), _ -> "");
    }

    private static boolean fails(Object since) {
        return since instanceof Result<?> result && result.isFailure();
    }

    @Test
    void theUncorruptedGrantFileReadsBackSoEveryRedBelowIsTheCorruption() {
        var read = BookStores.grantRecord(text(grant()));

        assertThat(read.isSuccess()).isTrue();
        assertThat(read.unwrap().baseline().vmstat()).isEqualTo(10);
        assertThat(BookStores.grantBudget(text(grant())).unwrap().b()).isEqualTo(100);
    }

    @ParameterizedTest
    @CsvSource({"epoch,epoch",
                "answer_seq,answer_seq",
                "b,b",
                "baseline,baseline",
                "baseline/at,at",
                "baseline/vmstat,vmstat",
                "baseline/roots,roots",
                "baseline/queue_oom_local,queue_oom_local",
                "baseline/docker,docker",
                "baseline/docker/oom_kill,oom_kill",
                "baseline/beside,beside",
                "baseline/beside/c1/oom_kill,oom_kill",
                "baseline/beside/c1/oom,oom",
                "baseline/docker/restarts,restarts",
                "baseline/docker/active_enter,active_enter",
                "baseline/roots/user.slice/oom_kill,oom_kill",
                "baseline/roots/user.slice/oom,oom"})
    void aMissingPrimitiveFailsTheReadNeverReadsAsZero(String path, String named) {
        var read = BookStores.grantRecord(without(path));

        assertThat(read.isFailure()).isTrue();
        assertThat(message(read)).contains(named);
    }

    @Test
    void aGrantFileWithoutItsBudgetFailsTheBudgetReadNeverReadsAsZero() {
        var grant = grant();

        grant.remove("b");
        assertThat(BookStores.grantBudget(text(grant)).isFailure()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"baseline/vmstat,WindowSample.vmstat",
                "baseline/queue_oom_local,WindowSample.queueOomLocal",
                "baseline/roots/user.slice/oom_kill,EventCounts.oomKill",
                "baseline/roots/user.slice/oom,EventCounts.oom",
                "baseline/docker/oom_kill,DockerMark.oomKill",
                "baseline/beside/c1/oom_kill,EventCounts.oomKill",
                "baseline/docker/restarts,DockerMark.restarts"})
    void aNegativeCounterFailsTheReadNeverReadsAsALowerBaseline(String path, String named) {
        var read = BookStores.grantRecord(with(path, -5));

        assertThat(read.isFailure()).isTrue();
        assertThat(message(read)).contains(named);
    }

    @ParameterizedTest
    @CsvSource({"baseline/vmstat",
                "baseline/queue_oom_local",
                "baseline/roots/user.slice/oom_kill",
                "baseline/roots/user.slice/oom",
                "baseline/docker/oom_kill",
                "baseline/beside/c1/oom_kill",
                "baseline/docker/restarts",
                "epoch",
                "answer_seq",
                "b"})
    void aCounterBeyondTheLongRangeFailsTheReadNeverWrapsAround(String path) {
        var beyond = new BigInteger("9223372036854775808");

        assertThat(BookStores.grantRecord(with(path, beyond)).isFailure()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"baseline/vmstat", "baseline/roots/user.slice/oom_kill", "baseline/beside/c1/oom_kill", "baseline/docker/restarts"})
    void aCounterThatIsNotAnIntegerFailsTheRead(String path) {
        assertThat(BookStores.grantRecord(with(path, "10")).isFailure()).isTrue();
        assertThat(BookStores.grantRecord(with(path, 1.5)).isFailure()).isTrue();
        assertThat(BookStores.grantRecord(with(path, null)).isFailure()).isTrue();
    }

    @Test
    void aTruncatedGrantFileFailsTheRead() {
        var whole = text(grant());

        assertThat(BookStores.grantRecord(whole.substring(0, whole.length() / 2)).isFailure()).isTrue();
        assertThat(BookStores.grantRecord(whole.substring(0, whole.length() - 1)).isFailure()).isTrue();
        assertThat(BookStores.grantRecord("").isFailure()).isTrue();
        assertThat(BookStores.grantRecord("{}").isFailure()).isTrue();
    }

    @Test
    void everyBaselineRecordRefusesANegativeCounterAtConstruction() {
        var at = UtcInstant.utcInstant(WindowFixture.START).unwrap();
        var docker = DockerMark.dockerMark(0, 0, ENTER);

        assertThatThrownBy(() -> EventCounts.eventCounts(-1, 0)).hasMessageContaining("EventCounts.oomKill");
        assertThatThrownBy(() -> EventCounts.eventCounts(0, -1)).hasMessageContaining("EventCounts.oom");
        assertThatThrownBy(() -> DockerMark.dockerMark(-1, 0, ENTER)).hasMessageContaining("DockerMark.oomKill");
        assertThatThrownBy(() -> DockerMark.dockerMark(0, -1, ENTER)).hasMessageContaining("DockerMark.restarts");
        assertThatThrownBy(() -> WindowSample.windowSample(at, -1, Picked.nothing(), 0, docker, Picked.nothing())).hasMessageContaining("WindowSample.vmstat");
        assertThatThrownBy(() -> WindowSample.windowSample(at, 0, Picked.nothing(), -1, docker, Picked.nothing())).hasMessageContaining("WindowSample.queueOomLocal");
    }

    @Test
    void aDeltaIsTheEndMinusTheStartAndNeverAFailureToSwallow() {
        assertThat(Counter.since(5, 10)).isEqualTo(Result.success(5L));
        assertThat(Counter.since(5, 5)).isEqualTo(Result.success(0L));
        assertThat(Counter.since(0, Long.MAX_VALUE)).isEqualTo(Result.success(Long.MAX_VALUE));
    }

    @Test
    void aNegativeStartIsNotADeltaOfFifteen() {
        assertThat(fails(Counter.since(-5, 10))).isTrue();
        assertThat(fails(Counter.since(-5, -5))).isTrue();
    }

    @Test
    void anEndBelowItsStartIsNotADeltaOfTheEnd() {
        assertThat(fails(Counter.since(10, 5))).isTrue();
        assertThat(fails(Counter.since(Long.MAX_VALUE, 0))).isTrue();
    }

    private static WindowFixture quiet(Path root) {
        return WindowFixture.under(root)
                            .vmstat(10)
                            .root("user.slice", 4, 2)
                            .root("temper.slice", 1, 1)
                            .queueLocal(2)
                            .docker(3, ENTER, WindowFixture.DOCKER_GROUP, 5)
                            .own(JOB, 0, 0);
    }

    private static boolean closeFails(WindowFixture fixture, WindowSample baseline) {
        return fixture.reader().close(baseline, fixture.ownOf(List.of(JOB)), FAILED).isFailure();
    }

    @Test
    void anEndOfTheWindowAtTheBaselineIsAWindowNotAFailure(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture, baseline)).isFalse();
    }

    @Test
    void aVmstatBelowItsBaselineFailsTheWindow(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture.vmstat(9), baseline)).isTrue();
    }

    @Test
    void aQueueCounterBelowItsBaselineFailsTheWindow(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture.queueLocal(1), baseline)).isTrue();
    }

    @Test
    void aRootChildKillCounterBelowItsBaselineFailsTheWindow(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture.root("user.slice", 3, 0), baseline)).isTrue();
    }

    @Test
    void aRootChildOomCounterBelowItsBaselineFailsTheWindow(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture.root("user.slice", 4, 1), baseline)).isTrue();
    }

    @Test
    void aDockerKillCounterBelowItsBaselineFailsTheWindowWhenTheUnitDidNotRestart(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture.docker(3, ENTER, WindowFixture.DOCKER_GROUP, 4), baseline)).isTrue();
    }

    @Test
    void aDockerKillCounterBelowItsBaselineIsTheRecreatedUnitOfARestartNotAFailure(@TempDir Path root) {
        var fixture = quiet(root);
        var baseline = fixture.reader().baseline().unwrap();

        assertThat(closeFails(fixture.docker(4, ENTER, WindowFixture.DOCKER_GROUP, 0), baseline)).isFalse();
    }
}

package org.pragmatica.temper.v2.ops.cutover;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// F5 of the install plan (C-INSTALL-PLAN): the bigboy agent is a USER unit of uid temper, and temper-rollback must stop and disable it through
/// that uid's own manager. The kind `temper-user` in v2-units names such a unit; any other kind still REFUSES. Honest limit [unverified: no real
/// host]: the fake models `--machine=temper@.host` as a manager that is up (or down while fake/temper-um-down exists), without enable links.
class CutoverUserUnitIT {
    private static final String AGENT = "fake/units/temper-user/temper-agent.service";
    private static final String TEMPER_USER = "systemctl --user --machine=temper@.host";

    private static CutoverIT.Host stoppedWithAgent(Path dir, String listLine) throws Exception {
        var h = CutoverIT.fresh(dir);
        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(stop.rc()).as(stop.output()).isZero();
        Files.writeString(h.cut().resolve("v2-units"), listLine + "\n");
        h.put(AGENT, CutoverIT.ACTIVE_V2_UNIT);
        return h;
    }

    @Test
    void aTemperUserLine_withTheAgentActive_isStoppedAndDisabledByTheRollback(@TempDir Path dir) throws Exception {
        var h = stoppedWithAgent(dir, "temper-user temper-agent.service");

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as("the rollback ends green: " + back.output()).isZero();
        assertThat(h.get(AGENT)).as("the agent's user unit is stopped after the rollback").contains("active=inactive");
        assertThat(h.get(AGENT)).as("the agent's user unit is disabled after the rollback").contains("enabled=disabled");
        assertThat(h.calls()).as("through uid temper's own manager").contains(TEMPER_USER + " stop temper-agent.service", TEMPER_USER + " disable temper-agent.service");
    }

    @Test
    void anUnknownKind_stillRefuses_andChangesNothing(@TempDir Path dir) throws Exception {
        var h = stoppedWithAgent(dir, "temper-useer temper-agent.service");
        var before = h.snapshot();

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as("an unknown kind REFUSES: " + back.output()).isEqualTo(1);
        assertThat(back.output()).contains("REFUSE").contains("temper-useer temper-agent.service");
        assertThat(h.snapshot()).as("nothing was changed").isEqualTo(before);
        assertThat(h.get(AGENT)).as("the agent was not touched").contains("active=active").contains("enabled=enabled");
    }

    @Test
    void anAgentThatStaysActive_isRed(@TempDir Path dir) throws Exception {
        var h = stoppedWithAgent(dir, "temper-user temper-agent.service");
        h.put("fake/no-stop", "temper-agent.service\n");

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as("the final check names the agent: " + back.output()).isEqualTo(2);
        assertThat(back.output()).contains("v2 unit still on: temper-agent.service");
    }

    @Test
    void aTemperManagerThatDoesNotAnswer_refusesBeforeAnyAct(@TempDir Path dir) throws Exception {
        var h = stoppedWithAgent(dir, "temper-user temper-agent.service");
        h.put("fake/temper-um-down", "");
        var before = h.snapshot();
        var n = h.calls().size();

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as("an enabled agent would return with the manager: " + back.output()).isEqualTo(1);
        assertThat(h.snapshot()).as("nothing was changed").isEqualTo(before);
        assertThat(h.calls().subList(n, h.calls().size()).stream().filter(l -> l.matches(".* (stop|disable|start|enable) .*")).toList()).as("no act").isEmpty();
    }

    /// G-c (lead ruling): a rollback never stops halfway. The temper manager answered the preflight, then fails the stop: every other v2 unit and
    /// the whole v1 restore still happen, and the run ends RED naming the agent.
    @Test
    void aTemperManagerThatFailsMidAct_doesNotStopTheRestOfTheRollback_andIsRedNamingTheAgent(@TempDir Path dir) throws Exception {
        var h = CutoverIT.fresh(dir);
        assertThat(h.script("v1-stop", "--live", CutoverIT.TIP).rc()).isZero();
        CutoverIT.installV2(h);
        h.fail("systemctl", "--machine=temper@.host&stop", "Failed to connect to bus: Connection refused");

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as("RED, not a halt and not green: " + back.output()).isEqualTo(2);
        assertThat(back.output()).as("the agent is named").contains("v2 unit still on: temper-agent.service");
        assertThat(h.get("fake/units/system/temperd.service")).as("the system unit was still stopped").contains("active=inactive");
        assertThat(h.get("fake/containers/temper2-pg")).as("the v2 container was still stopped").contains("status=exited");
        assertThat(h.get("fake/containers/temper-pg")).as("v1 was still restored").contains("status=running");
        assertThat(h.get("fake/units/user/kiln.service")).as("v1's user units were still restored").contains("active=active");
    }

    @Test
    void aHostWithoutTheTemperAccount_noteAndSkip(@TempDir Path dir) throws Exception {
        var h = stoppedWithAgent(dir, "temper-user temper-agent.service");
        h.put("etc/passwd", h.get("etc/passwd").lines().filter(l -> !l.startsWith("temper:")).collect(java.util.stream.Collectors.joining("\n", "", "\n")));
        Files.delete(h.root().resolve(AGENT));

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as(back.output()).isZero();
        assertThat(back.output()).contains("note: v2 user unit temper-agent.service is not on this host");
    }

    @Test
    void theShippedList_namesTheAgentAsAUserUnit_andNothingIsUnverified(@TempDir Path dir) throws Exception {
        var lines = Files.readAllLines(CutoverIT.CUT.resolve("v2-units")).stream().filter(l -> !l.startsWith("#")).toList();

        assertThat(lines).as("the agent is a user unit of temper").anyMatch(l -> l.startsWith("temper-user temper-agent.service"));
        assertThat(lines).as("no system line for the agent").noneMatch(l -> l.startsWith("system temper-agent"));
        assertThat(lines).as("the names are fixed by the design").noneMatch(l -> l.contains("unverified"));
        assertThat(lines).as("temperd stays a system unit (G4)").anyMatch(l -> l.startsWith("system temperd.service"));
    }
}

package org.pragmatica.temper.v2.ops.cutover;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// Round 2 of #246 (C-V246-R1), over the same fake bigboy as [CutoverIT]: (1) a template name (`getty@.service`) is no unit `systemctl show`
/// can answer for, so the census never asks; (2) step 2 stops the services the listed timers trigger (stop only, no disable, nothing new under
/// ~aether) and the final check proves them inactive; (3) the guard of `cstate` that tells a container's absence by the list.
class CutoverRound2IT {
    private static final String SHOW_FAILS = "show&@.service";
    private static final String TEMPLATE_MSG = "Failed to get properties: template units cannot be shown";

    /// A host whose manager lists template files (system and user) that `show` refuses, next to an instance that runs as aether.
    private static CutoverIT.Host hostWithTemplates(Path dir) throws Exception {
        var h = CutoverIT.fresh(dir);
        h.put("fake/units/system/getty@.service", CutoverCensusIT.unit("enabled", "inactive", "root", "/sbin/agetty", "", ""));
        h.put("fake/units/user/app@.service", CutoverCensusIT.unit("static", "inactive", "", "/usr/bin/true", "", ""));
        h.put("fake/units/system/getty@tty1.service", CutoverCensusIT.unit("enabled", "active", "aether", "/sbin/agetty", "", ""));
        h.fail("systemctl", SHOW_FAILS, TEMPLATE_MSG);
        return h;
    }

    @Test
    void aTemplateName_isNeverShown_butItsInstancesAre(@TempDir Path dir) throws Exception {
        var h = hostWithTemplates(dir);

        var census = h.script("v1-stop", "--census");

        assertThat(census.rc()).as("a template file in the list must not make `show` fail the census: " + census.output()).isZero();
        assertThat(census.output()).as("an instance is a unit and stays read").contains("getty@tty1.service").doesNotContain("@.service");
        var live = h.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(live.rc()).as(live.output()).isZero();
        assertThat(h.calls().stream().filter(l -> l.startsWith("systemctl") && l.contains(" show ") && l.contains("@.service")).toList())
            .as("no `show` of a template name").isEmpty();
        assertThat(h.script("temper-rollback", "--live", CutoverIT.TIP).rc()).as("the rollback reads the same list").isZero();
    }

    private static void activeTriggered(CutoverIT.Host h) throws Exception {
        h.put("fake/units/user/bb-co-gc.service", CutoverCensusIT.unit("enabled", "active", "aether", "/home/aether/bin/gc", "", ""));
        h.put("fake/units/user/bb-co-gc-pressure.service", CutoverCensusIT.unit("static", "active", "aether", "/home/aether/bin/gc", "", ""));
        h.put("fake/units/user/temper-alarm.service", CutoverCensusIT.unit("static", "active", "aether", "/home/aether/bin/alarm", "", ""));
        h.put("fake/units/system/bb-jdk-update.service", CutoverCensusIT.unit("static", "active", "root", "/usr/local/bin/bb-jdk-update", "", ""));
    }

    @Test
    void aTimersServiceActiveAtStep2_isStopped_notDisabled_andTheRollbackLeavesItToItsTimer(@TempDir Path dir) throws Exception {
        var h = CutoverIT.fresh(dir);
        activeTriggered(h);
        var links = h.checksums("home/aether");

        var out = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        for (var u : List.of("user/bb-co-gc.service", "user/bb-co-gc-pressure.service", "user/temper-alarm.service", "system/bb-jdk-update.service")) {
            assertThat(h.get("fake/units/" + u)).as("the service a listed timer triggers is stopped: " + u).contains("active=inactive");
        }
        assertThat(h.get("fake/units/user/bb-co-gc.service")).as("stopped, never disabled").contains("enabled=enabled");
        assertThat(h.calls().stream().filter(l -> l.matches(".*\\b(disable|mask)\\b.*\\.service$") && !l.contains("kiln.service") && !l.contains("temper-controller.service")).toList())
            .as("no disable of a service a timer triggers").isEmpty();
        var after = h.checksums("home/aether");
        var removed = new java.util.TreeSet<>(links.keySet()); removed.removeAll(after.keySet());
        assertThat(removed).as("still only the five enable links go from ~aether").containsExactlyInAnyOrderElementsOf(CutoverIT.LINKS);

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        assertThat(back.rc()).as("the rollback ends green: the record never held the services: " + back.output()).isZero();
        assertThat(h.get("fake/units/user/bb-co-gc.timer")).as("the timer is back, it re-fires its service").contains("active=active");
        assertThat(h.get("fake/units/user/bb-co-gc.service")).as("a stopped service is not started again by the rollback").contains("active=inactive");
    }

    @Test
    void aTimersServiceStillActiveAtTheFinalCheck_isRed(@TempDir Path dir) throws Exception {
        var user = CutoverIT.fresh(java.nio.file.Files.createDirectories(dir.resolve("u")));
        activeTriggered(user);
        user.put("fake/no-stop", "bb-co-gc.service\n");
        var u = user.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(u.rc()).as(u.output()).isEqualTo(2);
        assertThat(u.output()).as("RED names the service that is still on").contains("RED").contains("bb-co-gc.service");

        var system = CutoverIT.fresh(java.nio.file.Files.createDirectories(dir.resolve("s")));
        activeTriggered(system);
        system.put("fake/no-stop", "bb-jdk-update.service\n");
        var s = system.script("v1-stop", "--live", CutoverIT.TIP);
        assertThat(s.rc()).as(s.output()).isEqualTo(2);
        assertThat(s.output()).contains("RED").contains("bb-jdk-update.service");
    }

    /// The guard of `cstate`: a container the second list no longer has is ABSENT by the list, never a failed `docker inspect` that bails the read
    /// (REFUSE, nothing recorded). The fake removes kiln-pg right after the first list, so the second list (the one the record reads) lacks it.
    @Test
    void aContainerThatVanishesBetweenTheTwoDockerLists_isRecordedAbsent_notABailedRead(@TempDir Path dir) throws Exception {
        var h = CutoverIT.fresh(dir);
        h.put("fake/vanish-after-ps", "kiln-pg\n");

        var out = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(out.output()).as("no read bailed on the vanished container").doesNotContain("cannot read");
        assertThat(h.has(CutoverIT.RECORD)).as("the record was written: " + out.output()).isTrue();
        assertThat(h.get(CutoverIT.RECORD)).contains("container kiln-pg absent -").contains("container temper-pg running unless-stopped");
    }
}

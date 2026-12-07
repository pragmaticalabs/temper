package org.pragmatica.temper.v2.ops.cutover;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// S2 of fixlist B6 round 1 (the census), reconciled to C-BB-AETHER-HUMAN: the owner's account stays live and runs its own units, so a unit that
/// runs as aether and is not in the stop list is REPORTED and left alone, never a REFUSE [guess: the owner settles it at the rehearsal]. What
/// stays from S2: membership is WHO a unit runs as (resolved uid, numeric User=, drop-ins, a timer through its service, every unit of aether's
/// user manager), never the text "aether" in a unit.
class CutoverCensusIT {
    static String unit(String enabled, String active, String user, String exec, String triggers, String dropinUser) {
        return "enabled=" + enabled + "\nactive=" + active + "\nuser=" + user + "\nexec=" + exec + "\nwd=\ntriggers=" + triggers + "\n"
               + (dropinUser.isEmpty() ? "" : "dropin-user=" + dropinUser + "\n");
    }

    /// A member by a route that is not the text "aether" in the unit (file under fake/units -> content), and the name the census must print.
    static final Map<String, Map<String, String>> MEMBERS = new TreeMap<>(Map.<String, Map<String, String>>of(
        "zz-late.timer", Map.of("system/zz-late.timer", unit("enabled", "active", "root", "/usr/bin/true", "zz-late.service", ""),
                                "system/zz-late.service", unit("static", "inactive", "1001", "/usr/bin/true", "", "")),
        "zz-num.service", Map.of("system/zz-num.service", unit("enabled", "active", "1001", "/usr/bin/true", "", "")),
        "zz-drop.service", Map.of("system/zz-drop.service", unit("enabled", "active", "root", "/usr/bin/true", "", "aether")),
        "zz-docker.service", Map.of("user/zz-docker.service", unit("enabled", "active", "", "/usr/bin/docker run -d busybox", "", ""))));

    @Test
    void census_printsWhatRunsAsAether_byUid_andChangesNothing(@TempDir Path dir) throws Exception {
        var h = CutoverItemsIT.host(dir, "c");
        for (var m : MEMBERS.values()) { for (var f : m.entrySet()) { h.put("fake/units/" + f.getKey(), f.getValue()); } }
        h.put("fake/units/system/zz-mention.service", unit("enabled", "active", "root", "/usr/bin/echo aether is only named here", "", ""));
        var before = h.snapshot();

        var out = h.script("v1-stop", "--census");

        assertThat(out.rc()).as(out.output()).isZero();
        MEMBERS.keySet().forEach(n -> assertThat(out.output()).as("a member by uid, not by text: " + n).contains(n));
        assertThat(out.output()).as("a unit that only names aether is no member").doesNotContain("zz-mention");
        assertThat(h.snapshot()).isEqualTo(before);
        assertThat(CutoverIT.mutatingCalls(h)).isEmpty();
        assertThat(h.has(CutoverIT.RECORD)).isFalse();
    }

    @Test
    void aMemberTheListDoesNotName_isReportedAndLeftAlone_notARefusal(@TempDir Path dir) throws Exception {
        var h = CutoverItemsIT.host(dir, "r");
        for (var m : MEMBERS.values()) { for (var f : m.entrySet()) { h.put("fake/units/" + f.getKey(), f.getValue()); } }

        var out = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(out.output()).contains("not in the stop list").contains("aether-thing.service").contains("zz-late.timer").contains("desktop-sync.service");
        for (var f : List.of("system/zz-late.timer", "system/zz-num.service", "system/zz-drop.service", "user/zz-docker.service")) {
            assertThat(h.get("fake/units/" + f)).as("left alone: " + f).contains("enabled=enabled").contains("active=active");
        }
        assertThat(h.get("fake/units/system/aether-thing.service")).contains("active=active");
        assertThat(CutoverIT.stoppedViolations(h)).isEmpty();
    }
}

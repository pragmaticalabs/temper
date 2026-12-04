package org.pragmatica.temper.dist;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// S2 of fixlist B6 round 1 (the census). Invariant: the v1 set is defined by WHO a thing runs as (aether's resolved uid), not by text in
/// it. Every system unit whose service runs as aether (numeric `User=`, drop-ins, a timer through the service it starts), every unit of
/// aether's user manager, aether's crontab and at queue is a member; a member absent from v1-units makes v1-stop REFUSE; a v1-units entry
/// (glob included) that matches a unit that does not run as aether makes it REFUSE too; a unit that merely names aether in its text is no member.
class CutoverCensusIT {
    static String unit(String enabled, String active, String user, String exec, String triggers, String dropinUser) {
        return "enabled=" + enabled + "\nactive=" + active + "\nuser=" + user + "\nexec=" + exec + "\nwd=\ntriggers=" + triggers + "\n"
               + (dropinUser.isEmpty() ? "" : "dropin-user=" + dropinUser + "\n");
    }

    /// A v1 member the list misses, by a route that is not the text "aether" in the unit (name -> file under fake/units).
    static final Map<String, Map<String, String>> MISSED_MEMBERS = new TreeMap<>(Map.<String, Map<String, String>>of(
        "a timer whose static service has User=1001 (aether)", Map.of(
            "system/zz-late.timer", unit("enabled", "active", "root", "/usr/bin/true", "zz-late.service", ""),
            "system/zz-late.service", unit("static", "inactive", "1001", "/usr/bin/true", "", "")),
        "a timer whose Unit= names a differently named service of aether", Map.of(
            "system/zz-tick.timer", unit("enabled", "active", "root", "/usr/bin/true", "zz-job.service", ""),
            "system/zz-job.service", unit("static", "inactive", "aether", "/usr/bin/true", "", "")),
        "a service with a numeric User=1001", Map.of(
            "system/zz-num.service", unit("enabled", "active", "1001", "/usr/bin/true", "", "")),
        "a root unit with a drop-in User=aether", Map.of(
            "system/zz-drop.service", unit("enabled", "active", "root", "/usr/bin/true", "", "aether")),
        "a user unit running /usr/bin/docker run (nothing in it names aether)", Map.of(
            "user/zz-docker.service", unit("enabled", "active", "", "/usr/bin/docker run -d busybox", "", ""))));

    static void putAll(CutoverIT.Host h, Map<String, String> files) throws Exception {
        for (var f : files.entrySet()) { h.put("fake/units/" + f.getKey(), f.getValue()); }
    }

    static List<String> refusedBeforeAnyAct(CutoverIT.Host h, CutoverIT.Outcome stop, Map<String, String> before, String mention) throws Exception {
        var bad = new ArrayList<String>();
        if (stop.rc() != 1) { bad.add("rc " + stop.rc() + " instead of REFUSE (1): " + stop.output().lines().limit(3).toList()); }
        if (!stop.output().contains("REFUSE")) { bad.add("no REFUSE line"); }
        if (!stop.output().contains(mention)) { bad.add("the refusal does not name " + mention); }
        if (!h.snapshot().equals(before)) { bad.add("the host changed"); }
        if (h.has("var/lib/temper-cutover")) { bad.add("a record was written"); }
        if (h.calls().stream().anyMatch(l -> l.startsWith("usermod") || l.startsWith("pkill") || l.contains(" stop ") || l.contains(" disable "))) { bad.add("an act ran"); }
        return bad;
    }

    @Test
    void aMemberTheListMisses_refusesBeforeAnythingIsStopped(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var n = 0;
        for (var c : MISSED_MEMBERS.entrySet()) {
            var h = CutoverIT.Host.create(Files.createDirectories(dir.resolve("m" + n++)), "$6$salt$hash", CutoverIT.V1_LIST);
            putAll(h, c.getValue());
            var before = h.snapshot();

            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

            refusedBeforeAnyAct(h, stop, before, "zz-").forEach(v -> failures.add(c.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void census_listsWhatRunsAsAether_byUid(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", List.of("# nothing listed yet"));
        for (var c : MISSED_MEMBERS.values()) { putAll(h, c); }
        var before = h.snapshot();

        var census = h.script("v1-stop", "--census");

        assertThat(census.rc()).as(census.output()).isZero();
        assertThat(census.output()).contains("system zz-late.timer", "system zz-tick.timer", "system zz-num.service", "system zz-drop.service", "user zz-docker.service");
        assertThat(census.output()).doesNotContain("ssh.service", "cron.service");
        assertThat(h.snapshot()).isEqualTo(before);
    }

    /// A list entry that matches something not running as aether is a bug of the list: `system bb-*` stopping a root unit, a glob reaching ssh.service.
    @Test
    void aListEntryMatchingAUnitThatIsNotAethers_refuses(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var cases = new TreeMap<String, List<String>>(Map.of(
            "system bb-* matches a root unit bb-agent.service", List.of("system bb-*", "bb-agent.service"),
            "system *.service matches ssh.service and cron.service", List.of("system *.service", "ssh.service")));
        var n = 0;
        for (var c : cases.entrySet()) {
            var list = new ArrayList<>(CutoverIT.V1_LIST);
            list.add(c.getValue().get(0));
            var h = CutoverIT.Host.create(Files.createDirectories(dir.resolve("g" + n++)), "$6$salt$hash", list);
            h.put("fake/units/system/bb-agent.service", unit("enabled", "active", "root", "/usr/local/bin/bb-agent", "", ""));
            var before = h.snapshot();

            var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

            refusedBeforeAnyAct(h, stop, before, c.getValue().get(1)).forEach(v -> failures.add(c.getKey() + ": " + v));
            if (h.calls().stream().anyMatch(l -> l.contains("ssh.service") && (l.contains(" stop ") || l.contains(" disable ")))) { failures.add(c.getKey() + ": ssh.service was touched"); }
        }
        assertThat(failures).isEmpty();
    }

    /// Text is not membership: root-run units that only mention aether's name or home are none of v1-stop's business: no refusal, never stopped.
    @Test
    void aUnitThatOnlyNamesAetherInItsText_isNoMember(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", CutoverIT.V1_LIST);
        h.put("fake/units/system/zz-backup.service", "enabled=enabled\nactive=active\nuser=root\nexec=/usr/bin/tar -C /home/aether -cf /backup/aether.tar .\nwd=\ntriggers=\n");
        h.put("fake/units/system/zz-work.service", "enabled=enabled\nactive=active\nuser=root\nexec=/usr/bin/true\nwd=/home/aether/w\ntriggers=\n");

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(stop.rc()).as(stop.output()).isZero();
        assertThat(h.get("fake/units/system/zz-backup.service")).contains("active=active");
        assertThat(h.get("fake/units/system/zz-work.service")).contains("enabled=enabled", "active=active");
        assertThat(h.calls()).noneMatch(l -> l.contains("zz-backup") && (l.contains(" stop ") || l.contains(" disable ")));
        assertThat(h.script("v1-stop", "--census").output()).doesNotContain("zz-backup", "zz-work");
    }

    /// Cron files: a job that runs as aether (user field) is a member v1-stop cannot handle (REFUSE); a comment that mentions aether is not.
    @Test
    void aCronFileIsJudgedByItsUserField_notByTheWord(@TempDir Path dir) throws Exception {
        var mention = CutoverIT.Host.create(Files.createDirectories(dir.resolve("a")), "$6$salt$hash", CutoverIT.V1_LIST);
        mention.put("etc/cron.d/backup", "# the aether tar job moved to a systemd timer\n0 3 * * * root /usr/bin/true\n");

        var ok = mention.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(ok.rc()).as("a comment naming aether is no member: " + ok.output()).isZero();

        var runs = CutoverIT.Host.create(Files.createDirectories(dir.resolve("b")), "$6$salt$hash", CutoverIT.V1_LIST);
        runs.put("etc/cron.d/sockwatch", "*/5 * * * * aether /home/aether/bin/bb-sockwatch\n");
        var before = runs.snapshot();

        var stop = runs.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(refusedBeforeAnyAct(runs, stop, before, "sockwatch")).isEmpty();
    }

    /// user@<uid>.service has User=%i: it runs AS aether's uid, so the census finds it (read only). Whether v1-units must list it or the census
    /// exempts it as the user manager is lane B's decision; this test only forbids hiding it.
    @Test
    void census_findsTheUserManagerService_becauseItRunsAsAether(@TempDir Path dir) throws Exception {
        var h = CutoverIT.Host.create(dir, "$6$salt$hash", List.of("# nothing listed yet"));
        h.put("fake/units/system/user@1001.service", unit("static", "active", "1001", "/usr/lib/systemd/systemd --user", "", ""));

        var census = h.script("v1-stop", "--census");

        assertThat(census.rc()).as(census.output()).isZero();
        assertThat(census.output()).contains("system user@1001.service");
    }
}

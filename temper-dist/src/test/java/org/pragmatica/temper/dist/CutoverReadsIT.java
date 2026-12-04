package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// S3 of fixlist B6 round 1 (three-way reads). Every host read of cutover-lib / v1-stop / temper-rollback is read, absent or unreadable, and an
/// unreadable read REFUSES: it must never collapse into "nothing there" (no `2>/dev/null |` without pipefail, no `set -- $(...)` that aborts or
/// collapses). The tests are behavioural: a fake tool fails, and the script must answer REFUSE (exit 1, nothing changed, no record) before
/// step 2 acts, or exit non-zero with the state it left named (never exit 0, never an abort with the host half changed and no rollback line).
/// Each "control" scenario is the absent case that stays green, so a blanket REFUSE cannot pass.
class CutoverReadsIT {
    static final String RECORD = "var/lib/temper-cutover";
    static final Pattern MUTATING = Pattern.compile("^(usermod|passwd -d|gpasswd|pkill|loginctl (disable|enable)-linger|crontab .*-r\\b|atrm|"
                                                    + "systemctl .*\\b(stop|start|disable|enable|mask)\\b|docker (stop|start|update|rm))");

    static CutoverIT.Host host(Path dir, String name) throws Exception {
        return CutoverIT.Host.create(Files.createDirectories(dir.resolve(name)), "$6$salt$hash", CutoverIT.V1_LIST);
    }

    static List<String> mutatingCalls(CutoverIT.Host h) throws IOException {
        return h.calls().stream().filter(l -> MUTATING.matcher(l).find()).toList();
    }

    /// REFUSE as the contract defines it: exit 1, a REFUSE line, nothing changed, no record, no mutating call.
    static List<String> refusedUntouched(CutoverIT.Host h, CutoverIT.Outcome out, Map<String, String> before) throws Exception {
        var bad = new ArrayList<String>();
        if (out.rc() != 1) { bad.add("exit " + out.rc() + ", wanted REFUSE (1): " + tail(out)); return bad; }
        if (!out.output().contains("REFUSE")) { bad.add("exit 1 without a REFUSE line"); }
        if (h.has(RECORD + "/v1-record")) { bad.add("a record was written"); }
        if (!h.snapshot().equals(before)) { bad.add("the host changed"); }
        mutatingCalls(h).forEach(c -> bad.add("a mutating call ran: " + c));
        return bad;
    }

    /// A read that fails during the rollback: exit 0 is the lie; exit 1 must have changed nothing and kept the record; exit 2 must say RED.
    static List<String> neverGreen(CutoverIT.Host h, CutoverIT.Outcome out, Map<String, String> after) throws Exception {
        var bad = new ArrayList<String>();
        switch (out.rc()) {
            case 0 -> bad.add("the rollback exited 0 although a read failed: " + tail(out));
            case 1 -> {
                if (!h.has(RECORD + "/v1-record")) { bad.add("exit 1 but the record is gone"); }
                if (!h.snapshot().equals(after)) { bad.add("exit 1 (\"nothing was changed\") but the host changed"); }
            }
            case 2 -> { if (!out.output().contains("RED")) { bad.add("exit 2 without a RED line"); } }
            default -> bad.add("exit " + out.rc());
        }
        return bad;
    }

    static String tail(CutoverIT.Outcome out) {
        var lines = out.output().lines().filter(l -> !l.startsWith("DRY") && !l.startsWith("act ")).toList();
        return String.join(" | ", lines.subList(Math.max(0, lines.size() - 3), lines.size()));
    }

    /// Runs a scenario in DRY and in live mode; the answer must hold for both (a DRY run that reads a failure as "nothing" lies about the plan).
    static void bothModes(List<String> failures, Path dir, String what, Fixture fixture) throws Exception {
        var n = 0;
        for (var mode : List.of(new String[] {}, new String[] {"--live", CutoverIT.TIP})) {
            var h = host(dir, what.replaceAll("\\W", "") + n++);
            fixture.apply(h);
            var before = h.snapshot();
            var out = h.script("v1-stop", mode);
            refusedUntouched(h, out, before).forEach(v -> failures.add(what + " (" + (mode.length == 0 ? "DRY" : "live") + "): " + v));
        }
    }

    interface Fixture { void apply(CutoverIT.Host h) throws Exception; }

    @Test
    void aSystemctlShowThatFailsOnOneUnit_refuses_insteadOfReadingNoUserAndNothingToStop(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        bothModes(failures, dir, "show fails on kiln.service", h -> h.fail("systemctl", "show&kiln.service", "Failed to get properties: Connection timed out"));
        bothModes(failures, dir, "show fails on a system unit the list does not name", h -> h.fail("systemctl", "show&ssh.service", "Failed to get properties: Connection timed out"));
        bothModes(failures, dir, "show fails in aether's user manager", h -> h.fail("systemctl", "--user&show", "Failed to get properties: Transport endpoint is not connected"));
        bothModes(failures, dir, "control: list-units fails", h -> h.fail("systemctl", "list-units&--no-legend", "Failed to list units"));
        assertThat(failures).isEmpty();
    }

    @Test
    void aSystemctlShowThatFailsDuringTheRollback_isNeverGreen(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var faults = new LinkedHashMap<String, String[]>();
        faults.put("show fails on a v2 unit", new String[] {"show&temperd.service", "Failed to get properties: Connection timed out"});
        faults.put("show fails on a recorded v1 unit", new String[] {"show&kiln.service", "Failed to get properties: Connection timed out"});
        var n = 0;
        for (var f : faults.entrySet()) {
            var h = host(dir, "r" + n++);
            assertThat(h.script("v1-stop", "--live", CutoverIT.TIP).rc()).isZero();
            for (var u : CutoverIT.V2_UNITS) { h.put("fake/units/system/" + u, "enabled=enabled\nactive=active\nuser=temper\nexec=/opt/temper/bin\nwd=\n"); }
            var after = h.snapshot();
            h.fail("systemctl", f.getValue()[0], f.getValue()[1]);
            neverGreen(h, h.script("temper-rollback", "--live", CutoverIT.TIP), after).forEach(v -> failures.add(f.getKey() + ": " + v));
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aDockerDaemonThatCannotBeReached_isNotAnAbsentContainer(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        bothModes(failures, dir, "docker inspect: daemon unreachable",
                  h -> h.fail("docker", "inspect", "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?"));
        assertThat(failures).isEmpty();

        var h = host(dir, "rb");
        assertThat(h.script("v1-stop", "--live", CutoverIT.TIP).rc()).isZero();
        var after = h.snapshot();
        h.fail("docker", "inspect", "Cannot connect to the Docker daemon at unix:///var/run/docker.sock. Is the docker daemon running?");
        assertThat(neverGreen(h, h.script("temper-rollback", "--live", CutoverIT.TIP), after)).as("rollback with the daemon down").isEmpty();
    }

    @Test
    void aContainerThatIsReallyAbsent_staysANote_notARefusal(@TempDir Path dir) throws Exception {
        var h = host(dir, "c");
        Files.delete(h.root().resolve("fake/containers/temper-pg"));

        var out = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(out.output()).contains("temper-pg is not on this host");
    }

    @Test
    void aCrontabThatCannotBeRead_isNotNoCrontab(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        bothModes(failures, dir, "crontab -l: must be privileged", h -> h.fail("crontab", "-l", "crontab: must be privileged to use -u"));
        assertThat(failures).isEmpty();
    }

    @Test
    void aCrontabThatIsReallyAbsent_staysGreen(@TempDir Path dir) throws Exception {
        var h = host(dir, "c");
        Files.delete(h.root().resolve("var/spool/cron/crontabs/aether"));

        var out = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(out.rc()).as(out.output()).isZero();
    }

    @Test
    void aLockStatusOrAGroupFileThatCannotBeRead_refuses(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        bothModes(failures, dir, "passwd -S fails", h -> h.fail("passwd", "-S", "passwd: Permission denied"));
        bothModes(failures, dir, "etc/group is missing", h -> Files.delete(h.root().resolve("etc/group")));
        assertThat(failures).isEmpty();
    }

    @Test
    void theCensusReadsRootOnlyFacts_soItRefusesWithoutRoot(@TempDir Path dir) throws Exception {
        var h = host(dir, "n");
        h.put("fake/uid", "1001\n");
        var before = h.snapshot();

        var out = h.script("v1-stop", "--census");

        assertThat(out.rc()).as(out.output()).isEqualTo(1);
        assertThat(out.output()).contains("REFUSE").doesNotContain("# census");
        assertThat(h.snapshot()).isEqualTo(before);
    }

    @Test
    void aUserManagerThatIsDownWhileLingerIsOn_orHasAnEnabledUnitOutsideDotWants_refuses(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        bothModes(failures, dir, "user manager down, linger on, no .wants link", h -> {
            h.fail("systemctl", "--user", "Failed to connect to bus: No such file or directory");
            Files.delete(h.root().resolve("home/aether/.config/systemd/user/default.target.wants/bb-watch.service"));
        });
        bothModes(failures, dir, "user manager down, linger off, enabled link under default.target.requires", h -> {
            h.fail("systemctl", "--user", "Failed to connect to bus: No such file or directory");
            Files.delete(h.root().resolve("home/aether/.config/systemd/user/default.target.wants/bb-watch.service"));
            Files.delete(h.root().resolve("var/lib/systemd/linger/aether"));
            h.put("home/aether/.config/systemd/user/default.target.requires/bb-watch.service", "");
        });
        assertThat(failures).isEmpty();
    }

    private static final String ALIAS = "alias-of=%s\n";

    @Test
    void aGlobThatMatchesAnAlias_neverAbortsHalfWay(@TempDir Path dir) throws Exception {
        var h = host(dir, "a");
        h.put("fake/units/system/bb-co-gc-old.service", ALIAS.formatted("bb-co-gc-run.service"));
        var before = h.snapshot();

        var stop = h.script("v1-stop", "--live", CutoverIT.TIP);

        var bad = new ArrayList<String>();
        switch (stop.rc()) {
            case 0 -> bad.addAll(CutoverIT.stoppedViolations(h));
            case 1 -> {
                if (h.has(RECORD + "/v1-record")) { bad.add("exit 1 (\"nothing was changed\") but the record was written"); }
                if (!h.snapshot().equals(before)) { bad.add("exit 1 (\"nothing was changed\") but the host changed"); }
            }
            case 2 -> { if (!stop.output().contains("restore with:")) { bad.add("RED without the rollback line"); } }
            default -> bad.add("exit " + stop.rc());
        }
        assertThat(bad).as(tail(stop)).isEmpty();
    }

    @Test
    void aV2GlobThatMatchesAnAlias_neverAbortsTheRollbackHalfWay(@TempDir Path dir) throws Exception {
        var h = host(dir, "ra");
        assertThat(h.script("v1-stop", "--live", CutoverIT.TIP).rc()).isZero();
        h.put("fake/units/system/temper-agent.service", "enabled=enabled\nactive=active\nuser=temper\nexec=/opt/temper/bin\nwd=\n");
        h.put("fake/units/system/temper-agent-old.service", ALIAS.formatted("temper-agent.service"));
        var after = h.snapshot();

        var back = h.script("temper-rollback", "--live", CutoverIT.TIP);

        var bad = new ArrayList<String>();
        switch (back.rc()) {
            case 0 -> { if (!h.get("fake/units/system/temper-agent.service").contains("active=inactive")) { bad.add("exit 0 with the v2 agent still on"); } }
            case 1 -> {
                if (!h.has(RECORD + "/v1-record")) { bad.add("exit 1 but the record is gone"); }
                if (!h.snapshot().equals(after)) { bad.add("exit 1 (\"nothing was changed\") but the host changed"); }
            }
            case 2 -> { if (!back.output().contains("RED")) { bad.add("exit 2 without RED"); } }
            default -> bad.add("exit " + back.rc());
        }
        assertThat(bad).as(tail(back)).isEmpty();
    }
}

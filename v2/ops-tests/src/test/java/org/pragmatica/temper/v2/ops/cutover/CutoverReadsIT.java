package org.pragmatica.temper.v2.ops.cutover;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;

/// S3 of fixlist B6 round 1 (three-way reads), by root-io (C-ROOT-IO 3): every host read of cutover-lib / v1-stop / temper-rollback is read,
/// absent or unreadable, and an unreadable read REFUSES (exit 1, nothing changed, no record) before step 2 acts, or is RED (exit 2, the state
/// named) once it acts; it never collapses into "nothing there". Each "control" scenario is the absent case that stays green, so a blanket
/// REFUSE cannot pass.
class CutoverReadsIT {
    static final String RECORD = "var/lib/temper-cutover";

    static List<String> mutatingCalls(CutoverIT.Host h) throws IOException { return CutoverIT.mutatingCalls(h); }

    /// REFUSE as the contract defines it: exit 1, a REFUSE line, nothing changed, no record, no mutating call.
    static List<String> refusedUntouched(CutoverIT.Host h, CutoverIT.Outcome out, Map<String, String> before) throws Exception {
        var bad = new ArrayList<String>();
        if (out.rc() != 1) { bad.add("exit " + out.rc() + ", wanted REFUSE (1): " + CutoverItemsIT.tail(out)); return bad; }
        if (!out.output().contains("REFUSE")) { bad.add("exit 1 without a REFUSE line"); }
        if (h.has(RECORD + "/v1-record")) { bad.add("a record was written"); }
        if (!h.snapshot().equals(before)) { bad.add("the host changed"); }
        mutatingCalls(h).forEach(c -> bad.add("a mutating call ran: " + c));
        return bad;
    }

    /// A read that fails once acts have begun: exit 0 is the lie; exit 1 must have changed nothing; exit 2 must say RED.
    static List<String> neverGreen(CutoverIT.Host h, CutoverIT.Outcome out, Map<String, String> before) throws Exception {
        var bad = new ArrayList<String>();
        switch (out.rc()) {
            case 0 -> bad.add("exited 0 although a read failed: " + CutoverItemsIT.tail(out));
            case 1 -> { if (!h.snapshot().equals(before)) { bad.add("exit 1 (\"nothing was changed\") but the host changed"); } }
            case 2 -> { if (!out.output().contains("RED")) { bad.add("exit 2 without a RED line"); } }
            default -> bad.add("exit " + out.rc());
        }
        return bad;
    }

    interface Fixture { void apply(CutoverIT.Host h) throws Exception; }

    /// Runs a scenario in DRY and in live mode; the answer must hold for both (a DRY run that reads a failure as "nothing" lies about the plan).
    static void bothModes(List<String> failures, Path dir, String what, Fixture fixture) throws Exception {
        var n = 0;
        for (var mode : List.of(new String[] {}, new String[] {"--live", CutoverIT.TIP})) {
            var h = CutoverItemsIT.host(dir, what.replaceAll("\\W", "") + n++);
            fixture.apply(h);
            var before = h.snapshot();
            refusedUntouched(h, h.script("v1-stop", mode), before).forEach(v -> failures.add(what + " (" + (mode.length == 0 ? "DRY" : "live") + "): " + v));
        }
    }

    @Test
    void aHostReadThatFailsBeforeAnyAct_refuses_inEveryMode(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        bothModes(failures, dir, "systemctl show fails on one unit", h -> h.fail("systemctl", "show&kiln.service", "Failed to get properties: Access denied"));
        bothModes(failures, dir, "systemctl list-unit-files fails (system)", h -> h.fail("systemctl", "list-unit-files", "Failed to list unit files"));
        bothModes(failures, dir, "systemctl list-units fails (system)", h -> h.fail("systemctl", "list-units", "Failed to list units"));
        bothModes(failures, dir, "docker ps fails", h -> h.fail("docker", "ps", "Cannot connect to the Docker daemon"));
        bothModes(failures, dir, "docker inspect fails on a container that exists", h -> h.fail("docker", "inspect&kiln-pg", "Got permission denied while trying to connect to the Docker daemon socket"));
        bothModes(failures, dir, "the user manager never answers", h -> h.put("fake/user-manager-down", ""));
        bothModes(failures, dir, "/etc/passwd is not a readable file (a directory)", h -> { Files.delete(h.root().resolve("etc/passwd")); Files.createDirectory(h.root().resolve("etc/passwd")); });
        assertThat(failures).isEmpty();
    }

    @Test
    void anAbsentContainerOrUnit_staysGreen_itIsNotAnUnreadableRead(@TempDir Path dir) throws Exception {
        var h = CutoverItemsIT.host(dir, "absent");
        Files.delete(h.root().resolve("fake/containers/temper-pg"));
        Files.delete(h.root().resolve("fake/units/system/bb-jdk-update.timer"));

        var out = h.script("v1-stop", "--live", CutoverIT.TIP);

        assertThat(out.rc()).as(out.output()).isZero();
        assertThat(out.output()).contains("temper-pg").contains("bb-jdk-update.timer").contains("not on this host");
        assertThat(h.get("fake/containers/kiln-pg")).contains("status=exited");
    }

    @Test
    void aReadThatFailsInTheRollback_neverEndsGreen(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var cases = new java.util.LinkedHashMap<String, Fixture>();
        cases.put("systemctl show fails on a recorded unit", h -> h.fail("systemctl", "show&kiln.service", "Failed to get properties"));
        cases.put("docker inspect fails on a recorded container", h -> h.fail("docker", "inspect&kiln-pg", "permission denied"));
        cases.put("docker ps fails", h -> h.fail("docker", "ps", "Cannot connect to the Docker daemon"));
        cases.put("the record is unreadable", h -> Files.setPosixFilePermissions(h.root().resolve(CutoverIT.RECORD), java.util.Set.of()));
        cases.put("the user manager never answers", h -> h.put("fake/user-manager-down", ""));
        var n = 0;
        for (var c : cases.entrySet()) {
            var h = CutoverItemsIT.stopped(dir, "rb" + n++);
            c.getValue().apply(h);
            var before = h.snapshot();
            neverGreen(h, h.script("temper-rollback", "--live", CutoverIT.TIP), before).forEach(v -> failures.add(c.getKey() + ": " + v));
            if (!h.has(CutoverIT.RECORD)) { failures.add(c.getKey() + ": the record is gone"); }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aReadThatFailsInTheFinalCheck_isRed_neverGreen(@TempDir Path dir) throws Exception {
        var failures = new ArrayList<String>();
        var cases = new java.util.LinkedHashMap<String, Fixture>();
        cases.put("ps fails", h -> h.fail("ps", "-e", "ps: cannot read /proc"));
        var n = 0;
        for (var c : cases.entrySet()) {
            var h = CutoverItemsIT.host(dir, "fc" + n++);
            c.getValue().apply(h);
            var out = h.script("v1-stop", "--live", CutoverIT.TIP);
            if (out.rc() != 2 || !out.output().contains("RED")) { failures.add(c.getKey() + ": exit " + out.rc() + ", wanted RED (2): " + CutoverItemsIT.tail(out)); }
        }
        assertThat(failures).isEmpty();
    }
}

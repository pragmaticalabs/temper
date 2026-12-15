package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/// `root-io --plan SUBCOMMAND` (C-SWITCH-R3 3): while plan mode is set, root-io refuses every verb that writes (REFUSE rc 12, nothing changed, no ledger line).
/// The switch is in the one writer, not in seed-host's discipline: a caller that forgets it in one path is still refused here. The reads still answer.
class RootIoPlanTest {
    static final int OK = 0;
    static final int REFUSE = 12;

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
        RootIoFixture.dir(fx.root.resolve("etc/temper"), "rwxr-xr-x");
        RootIoFixture.dir(fx.root.resolve("etc/systemd"), "rwxr-xr-x");
    }

    /// every verb that changes the host, with a well-formed call of it: host-exec counts, whatever its table says
    static Stream<List<String>> writingVerbs() {
        return Stream.of(List.of("write", "/etc/temper/x"),
                         List.of("write", "--mode", "0644", "/etc/temper/x"),
                         List.of("mkdir", "-p", "/etc/temper/d"),
                         List.of("remove", "/etc/temper/x"),
                         List.of("symlink", "target", "/etc/temper/l"),
                         List.of("ledger-append", "/etc/temper/ledger", "seed-host", "a".repeat(32), "b".repeat(32), "c".repeat(32), "d".repeat(40)),
                         List.of("install-archive", "--sha256", "0".repeat(64), "/srv/temper/controller-" + "a".repeat(40)),
                         List.of("install-tarball", "--digest", "sha256:" + "0".repeat(64), "/usr/local/lib/temper-tools/apache-maven-3.9.12"),
                         List.of("install-terra", "--pin", "0".repeat(40), "--digest", "sha256:" + "0".repeat(64), "--tar", "/srv/temper/incoming/terra-" + "0".repeat(12) + ".tar",
                                 "/srv/temper/m2-seed-terra-" + "0".repeat(12)),
                         List.of("install-from-commit", "--src", "/nowhere", "--commit", "a".repeat(40), "--dest", "/usr/local/lib/temper-v2"),
                         List.of("exchange", "/usr/local/lib/temper-v2.prev", "/usr/local/lib/temper-v2"),
                         List.of("host-exec", "--", "/usr/bin/systemctl", "daemon-reload"));
    }

    private TreeMap<String, String> snapshot() throws IOException {
        var m = new TreeMap<String, String>();

        try (var all = Files.walk(fx.root)) {
            for (var p : (Iterable<Path>) all::iterator) {
                m.put(fx.root.relativize(p).toString(), Files.isRegularFile(p) ? Files.readString(p) : "dir");
            }
        }

        return m;
    }

    @ParameterizedTest
    @MethodSource("writingVerbs")
    void aWritingVerbIsRefusedInPlanModeAndNothingChanges(List<String> verb) throws Exception {
        var before = snapshot();
        var args = new ArrayList<String>(List.of("--plan"));

        args.addAll(verb);

        var out = fx.call().run(args.toArray(String[]::new));

        assertThat(out.rc()).as(verb + ": " + out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).startsWith("REFUSE");
        assertThat(out.err()).contains("plan");
        assertThat(snapshot()).as("<<the host is as it was>>").isEqualTo(before);
        assertThat(Files.exists(fx.root.resolve("etc/temper/ledger"))).as("<<no ledger line, no ledger>>").isFalse();
    }

    /// a verb added to root-io is classified here too: the verbs of the test (reads and writes) are exactly root-io's COMMANDS
    @Test
    void everyVerbOfRootIoIsClassifiedByThisTest() throws Exception {
        var text = Files.readString(RootIoFixture.ROOT_IO);
        var start = text.indexOf("COMMANDS = {");
        var table = text.substring(start, text.indexOf("}", start));
        var verbs = new java.util.TreeSet<String>();
        var m = java.util.regex.Pattern.compile("\"([a-z0-9-]+)\": cmd_").matcher(table);

        while (m.find()) {
            verbs.add(m.group(1));
        }

        var known = new java.util.TreeSet<>(java.util.List.of("canon", "read", "show-from-commit", "host-read", "is-ancestor", "checkout-state", "terra-sha256", "terra-check"));

        writingVerbs().forEach(v -> known.add(v.get(0)));

        assertThat(verbs).isEqualTo(known);
    }

    @Test
    void theReadsStillAnswerInPlanMode() throws Exception {
        Files.writeString(fx.root.resolve("etc/temper/provisioned"), "temper 1001\n");
        RootIoFixture.mode(fx.root.resolve("etc/temper/provisioned"), "rw-r--r--");

        var canon = fx.call().run("--plan", "canon");
        var read = fx.call().run("--plan", "read", "/etc/temper/provisioned");
        var getent = fx.tool("getent", "echo 'root:x:0:0'");
        var hostRead = fx.call().run("--plan", "host-read", "--", getent.toString(), "passwd", "root");

        assertThat(canon.rc()).as(canon.err()).isEqualTo(OK);
        assertThat(read.rc()).as(read.err()).isEqualTo(OK);
        assertThat(read.out()).isEqualTo("temper 1001\n");
        assertThat(hostRead.rc()).as(hostRead.err()).isEqualTo(OK);
        assertThat(hostRead.out()).isEqualTo("root:x:0:0\n");
    }

    @Test
    void hostReadOfAToolThatActsIsRefusedInPlanModeAndTheToolNeverRuns() throws Exception {
        var marker = fx.base.resolve("ran");
        var systemctl = fx.tool("systemctl", "echo ran > " + marker + "; exit 0");

        for (var args : List.of(List.of("restart", "user@1001.service"), List.of("daemon-reload"), List.of("--user", "-M", "temper@", "restart", "temper-docker"))) {
            var command = new ArrayList<String>(List.of("--plan", "host-read", "--", systemctl.toString()));

            command.addAll(args);

            var out = fx.call().run(command.toArray(String[]::new));

            assertThat(out.rc()).as(args + ": " + out.err()).isEqualTo(REFUSE);
        }

        assertThat(Files.exists(marker)).as("<<the tool was never started>>").isFalse();
    }

    @Test
    void withoutPlanTheSameHostReadRuns() throws Exception {
        var marker = fx.base.resolve("ran");
        var systemctl = fx.tool("systemctl", "echo ran > " + marker + "; exit 0");

        assertThat(fx.call().run("host-read", "--", systemctl.toString(), "daemon-reload").rc()).isEqualTo(OK);
        assertThat(Files.exists(marker)).as("<<the control: plan mode is what stopped it>>").isTrue();
    }
}

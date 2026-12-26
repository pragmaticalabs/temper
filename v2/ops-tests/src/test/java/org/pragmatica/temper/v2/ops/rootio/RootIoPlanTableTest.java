package org.pragmatica.temper.v2.ops.rootio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;

/// C-SWITCH-R7: under `--plan`, root-io admits a host-read only if the WHOLE argv equals one entry of PLAN_READS, a closed table of exact argv templates
/// (a literal token, or a typed slot). No token before, inside or after a template is skipped. The enforcer is root-io's plan admission; the tool never starts
/// when it refuses. The entries are read from root-io's own table (a python -I load of the file), so a new entry is covered by the variants below at once.
class RootIoPlanTableTest {
    static final int REFUSE = 12;
    static final int OK = 0;

    /// one sample value per slot object of the table; a slot object that is not here fails the dump, so a new slot type needs a sample before it is admitted
    static final String DUMP = """
            import importlib.machinery, importlib.util, sys
            l = importlib.machinery.SourceFileLoader("rio", sys.argv[1])
            m = importlib.util.module_from_spec(importlib.util.spec_from_loader("rio", l))
            l.exec_module(m)
            table = m.PLAN_READS if isinstance(next(iter(m.PLAN_READS.values())), list) else {}
            if table:
                sample = {id(m.USER_NAME): "root", id(m.PACKAGE): "uidmap", id(m.TERM_NAME): "memtotal", id(m.USER_AT): "user@1001.service",
                          id(m.PID): "4242", id(m.SYSCTL_KEY): "net.ipv4.ip_local_port_range"}
            for base, entries in sorted(table.items()):
                for seam_only, tokens in entries:
                    out = []
                    for t in tokens:
                        if isinstance(t, str):
                            out.append(t)
                        elif isinstance(t, m.RootPath):
                            out.append(sys.argv[2] + t.paths[0])
                        elif isinstance(t, m.ProcFile):
                            out.append(sys.argv[2] + "/proc/4242/" + t.name)
                        else:
                            out.append(sample[id(t)])
                    print("\\t".join([base, str(seam_only)] + out))
            """;

    record Entry(String tool, boolean seamOnly, List<String> argv) {
        @Override
        public String toString() {
            return tool + " " + argv;
        }
    }

    @TempDir
    Path tmp;

    RootIoFixture fx;

    @BeforeEach
    void fixture() throws Exception {
        fx = new RootIoFixture(tmp);
    }

    /// the table, with every RootPath slot given a path under a placeholder root (the production table has the real root: the empty prefix)
    static List<Entry> entries(String rootPrefix) throws IOException, InterruptedException {
        var process = HermeticProcess.start(new ProcessBuilder("python3", "-B", "-I", "-S", "-c", DUMP, RootIoFixture.ROOT_IO.toString(), rootPrefix));
        var text = new String(process.getInputStream().readAllBytes());

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(new String(process.getErrorStream().readAllBytes())).isZero();
        assertThat(RootIoFixture.ROOT_IO.resolveSibling("__pycache__")).as("<<the dump wrote no bytecode into the real tree (the gate scans it)>>").doesNotExist();

        var all = new ArrayList<Entry>();

        // a root-io with no table of templates (the predicate form): one stand-in entry, so the variants below still run and are red by their own assertions
        if (text.isBlank()) {
            return List.of(new Entry("nsenter", false, List.of("-t", "4242", "-U", "-n", "--preserve-credentials", "sysctl", "-n", "net.ipv4.ip_local_port_range")));
        }

        for (var line : text.split("\n")) {
            var f = line.split("\t", -1);

            all.add(new Entry(f[0], Boolean.parseBoolean(f[1].toLowerCase()), List.of(f).subList(2, f.length)));
        }

        return all;
    }

    static Stream<Entry> table() throws Exception {
        return entries("/root-prefix").stream();
    }

    private Entry rooted(Entry e) {
        return new Entry(e.tool(), e.seamOnly(), e.argv().stream().map(t -> t.replace("/root-prefix", fx.root.toString())).toList());
    }

    private RootIoFixture.Out hostRead(Path tool, List<String> argv) throws Exception {
        var command = new ArrayList<String>(List.of("--plan", "host-read", "--", tool.toString()));

        command.addAll(argv);

        return fx.call().run(command.toArray(String[]::new));
    }

    private Path marked(String tool, Path marker) throws IOException {
        return fx.tool(tool, "echo ran >> " + marker + "; echo out; exit 0");
    }

    /// (a) a suffix `sysctl -n k` after any prefix used to be admitted
    @Test
    void anNsenterTouchArgvIsRefusedAndTheToolNeverRuns() throws Exception {
        var marker = fx.base.resolve("ran");
        var out = hostRead(marked("nsenter", marker), List.of("touch", "/victim", "sysctl", "-n", "k"));

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("plan table");
        assertThat(Files.exists(marker)).as("<<the tool was never started>>").isFalse();
    }

    @Test
    void rootIoHoldsAClosedTableOfExactTemplates() throws Exception {
        assertThat(entries("")).as("<<PLAN_READS is a table of argv templates>>").isNotEmpty().allSatisfy(e -> assertThat(e.argv()).isNotEmpty());
        assertThat(Files.readString(RootIoFixture.ROOT_IO)).as("<<no tail or suffix test in plan admission>>").doesNotContain("a[-3:-1]");
    }

    /// the control of (b): every entry, whole, is admitted and runs (an instrument that cannot say yes proves nothing when it says no)
    @ParameterizedTest
    @MethodSource("table")
    void everyEntryOfTheTableIsAdmittedWhole(Entry entry) throws Exception {
        var marker = fx.base.resolve("ran");
        var out = hostRead(marked(entry.tool(), marker), rooted(entry).argv());

        assertThat(out.rc()).as(entry + ": " + out.err()).isEqualTo(OK);
        assertThat(Files.exists(marker)).as("<<admitted: the tool ran>>").isTrue();
    }

    /// (b) an extra token before the template, one inside it and one after it: all three refused, the tool never started
    @ParameterizedTest
    @MethodSource("table")
    void anExtraTokenBeforeInsideOrAfterAnyEntryIsRefused(Entry entry) throws Exception {
        var marker = fx.base.resolve("ran");
        var tool = marked(entry.tool(), marker);
        var argv = rooted(entry).argv();
        var positions = new ArrayList<>(List.of(0, argv.size()));

        if (argv.size() >= 2) {
            positions.add(1);
        }

        for (var at : positions) {
            var changed = new ArrayList<>(argv);

            changed.add(at, "EXTRA");

            var out = hostRead(tool, changed);

            assertThat(out.rc()).as(entry + " + EXTRA at " + at + ": " + out.err()).isEqualTo(REFUSE);
            assertThat(out.err()).contains("plan table");
        }

        assertThat(Files.exists(marker)).as("<<no variant started the tool>>").isFalse();
    }

    /// the typed slots: a value of the wrong type is refused even in the right position
    @ParameterizedTest
    @MethodSource("wrongSlots")
    void aSlotValueOfTheWrongTypeIsRefused(String tool, List<String> argv) throws Exception {
        var marker = fx.base.resolve("ran");
        var out = hostRead(marked(tool, marker), argv);

        assertThat(out.rc()).as(argv + ": " + out.err()).isEqualTo(REFUSE);
        assertThat(Files.exists(marker)).isFalse();
    }

    static Stream<Arguments> wrongSlots() {
        return Stream.of(Arguments.of("sysctl", List.of("-n", "-w")),
                         Arguments.of("sysctl", List.of("-n", "a b")),
                         Arguments.of("sysctl", List.of("-n", "k\nx")),
                         Arguments.of("readlink", List.of("/etc/passwd")),
                         Arguments.of("readlink", List.of("-f", "/srv/temper/m2-seed")),
                         Arguments.of("systemctl", List.of("show", "-p", "Slice", "--value", "user@1001.service ")),
                         Arguments.of("systemctl", List.of("show", "-p", "Slice", "--value", "user@x.service")),
                         Arguments.of("systemctl", List.of("is-active", "user@1001.service")),
                         Arguments.of("nsenter", List.of("-t", "0", "-U", "-n", "--preserve-credentials", "sysctl", "-n", "k")),
                         Arguments.of("nsenter", List.of("-t", "4242", "-U", "-n", "--preserve-credentials", "touch", "-n", "k")),
                         Arguments.of("dpkg-query", List.of("--show", "-f", "${Version}\\n", "-x")));
    }

    /// outside the test seam the tool path is exact: a table name at any other path is refused (the seam is refused for uid 0, so this is the production rule)
    @Test
    void withoutTheSeamATableToolAtAnyOtherPathIsRefused() throws Exception {
        var marker = fx.base.resolve("ran");
        var out = fx.call().noSeam().run("--plan", "host-read", "--", marked("sysctl", marker).toString(), "-n", "net.ipv4.ip_local_port_range");

        assertThat(out.rc()).as(out.err()).isEqualTo(REFUSE);
        assertThat(out.err()).contains("plan table");
        assertThat(Files.exists(marker)).isFalse();
    }
}

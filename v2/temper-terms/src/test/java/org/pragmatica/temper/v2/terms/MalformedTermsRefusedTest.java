package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Refusal reasons terms-parse and terms-schema (83): a terms file that is not TOML, or breaks the closed schema (unknown
/// key, missing key, wrong type, range, presence rule), is refused by EVERY command that reads the file, never read as
/// a default or a partial value. Failure input: a malformed file that exits 0.
class MalformedTermsRefusedTest {
    private static final List<String> FILE_READERS = List.of("check", "get L", "get disk_floor", "derive q");
    private static final String C_BLOCK = """
        [terms.C]
        value = 2500000000
        provisional = true
        measured_in = "S3A"
        basis = "S3A temperd peak, +50%"

        """;
    private static final String P_BLOCK = """
        [terms.P]
        value = 1073742823
        provisional = true
        measured_in = "S3A"
        basis = "S3A temper-pg peak, m=0.25"

        """;

    record Case(String name, String text) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Case on(String name, String base, UnaryOperator<String> edit) {
        return new Case(name, edit.apply(base));
    }

    private static Case ctl(String name, UnaryOperator<String> edit) {
        return on(name, Fixtures.CONTROLLER, edit);
    }

    static Stream<Case> schemaCases() {
        var cases = new ArrayList<Case>();
        cases.add(new Case("empty file (valid toml, no keys)", ""));
        cases.add(new Case("truncated after a table header", Fixtures.CONTROLLER.substring(0, Fixtures.CONTROLLER.indexOf("[terms.C]") + 9)));
        cases.add(ctl("schema 2", t -> Fixtures.replace(t, "schema = 1", "schema = 2")));
        cases.add(ctl("schema 0", t -> Fixtures.replace(t, "schema = 1", "schema = 0")));
        cases.add(ctl("schema string", t -> Fixtures.replace(t, "schema = 1", "schema = \"1\"")));
        cases.add(ctl("schema bool", t -> Fixtures.replace(t, "schema = 1", "schema = true")));
        cases.add(ctl("schema float", t -> Fixtures.replace(t, "schema = 1", "schema = 1.0")));
        cases.add(ctl("schema missing", t -> Fixtures.replace(t, "schema = 1\n", "")));
        cases.add(ctl("host missing", t -> Fixtures.replace(t, "host = \"cloudbb-10\"\n", "")));
        cases.add(ctl("host int", t -> Fixtures.replace(t, "host = \"cloudbb-10\"", "host = 10")));
        cases.add(ctl("controller missing", t -> Fixtures.replace(t, "controller = true\n", "")));
        cases.add(ctl("controller int", t -> Fixtures.replace(t, "controller = true", "controller = 1")));
        cases.add(ctl("memtotal missing", t -> Fixtures.replace(t, "memtotal = 67108864000\n", "")));
        cases.add(ctl("memtotal string", t -> Fixtures.replace(t, "memtotal = 67108864000", "memtotal = \"67108864000\"")));
        cases.add(ctl("memtotal float", t -> Fixtures.replace(t, "memtotal = 67108864000", "memtotal = 67108864000.0")));
        cases.add(ctl("memtotal bool", t -> Fixtures.replace(t, "memtotal = 67108864000", "memtotal = true")));
        cases.add(ctl("memtotal negative", t -> Fixtures.replace(t, "memtotal = 67108864000", "memtotal = -1")));
        cases.add(ctl("memtotal over int64", t -> Fixtures.replace(t, "memtotal = 67108864000", "memtotal = 9223372036854775808")));
        cases.add(ctl("unknown top key", t -> Fixtures.replace(t, "schema = 1\n", "schema = 1\nextra = 1\n")));
        cases.add(ctl("m block missing", t -> Fixtures.dropBlock(t, "m")));
        cases.add(ctl("m.value int", t -> Fixtures.replace(t, "value = 0.25", "value = 1")));
        cases.add(ctl("m.value string", t -> Fixtures.replace(t, "value = 0.25", "value = \"0.25\"")));
        cases.add(ctl("m.provisional missing", t -> Fixtures.setField(t, "m", "provisional", "")));
        cases.add(ctl("m.provisional string", t -> Fixtures.setField(t, "m", "provisional", "provisional = \"yes\"")));
        cases.add(ctl("m.basis missing", t -> Fixtures.setField(t, "m", "basis", "")));
        cases.add(ctl("m.basis int", t -> Fixtures.setField(t, "m", "basis", "basis = 5")));
        cases.add(ctl("m.value missing", t -> Fixtures.setField(t, "m", "value", "")));
        cases.add(ctl("unknown m key", t -> Fixtures.replace(t, "[m]\n", "[m]\nextra = 1\n")));
        cases.add(ctl("unknown term name", t -> t + "\n[terms.Z]\nvalue = 1\nprovisional = true\nmeasured_in = \"none\"\nbasis = \"x\"\n"));
        cases.add(ctl("terms table missing", t -> dropAllTerms(t)));
        cases.add(ctl("terms not a table", t -> dropAllTerms(t).replace("memtotal = 67108864000\n", "memtotal = 67108864000\nterms = 1\n")));
        cases.add(ctl("measured_in S9", t -> Fixtures.setField(t, "terms.L", "measured_in", "measured_in = \"S9\"")));
        cases.add(ctl("measured_in lower case", t -> Fixtures.setField(t, "terms.L", "measured_in", "measured_in = \"s0\"")));
        cases.add(ctl("provisional=false with none", t -> Fixtures.setField(t, "terms.t_L", "provisional", "provisional = false")));
        cases.add(ctl("drift block missing", t -> Fixtures.dropBlock(t, "drift")));
        cases.add(ctl("drift.min_free_kbytes missing", t -> Fixtures.replace(t, "min_free_kbytes = 67584\n", "")));
        cases.add(ctl("drift.watermark_scale_factor missing", t -> Fixtures.replace(t, "watermark_scale_factor = 10\n", "")));
        cases.add(ctl("drift.min_free_kbytes string", t -> Fixtures.replace(t, "min_free_kbytes = 67584", "min_free_kbytes = \"67584\"")));
        cases.add(ctl("drift.watermark_scale_factor float", t -> Fixtures.replace(t, "watermark_scale_factor = 10", "watermark_scale_factor = 10.5")));
        cases.add(ctl("drift.min_free_kbytes negative", t -> Fixtures.replace(t, "min_free_kbytes = 67584", "min_free_kbytes = -1")));
        cases.add(ctl("unknown drift key", t -> Fixtures.replace(t, "[drift]\n", "[drift]\nextra = 1\n")));
        cases.add(on("C present on a non-controller host", Fixtures.nonController(), t -> t.replace("[terms.reserve]", C_BLOCK + "[terms.reserve]")));
        cases.add(on("P present on a non-controller host", Fixtures.nonController(), t -> t.replace("[terms.reserve]", P_BLOCK + "[terms.reserve]")));
        cases.add(ctl("controller=false with C and P present", t -> Fixtures.replace(t, "controller = true", "controller = false")));
        for (var term : Fixtures.TERM_NAMES) {
            cases.add(ctl("term " + term + " missing", t -> Fixtures.dropBlock(t, "terms." + term)));
            cases.add(ctl("term " + term + " unknown key", t -> Fixtures.replace(t, "[terms." + term + "]\n", "[terms." + term + "]\nextra = 1\n")));
            for (var field : Fixtures.FIELDS) {
                cases.add(ctl("term " + term + "." + field + " missing", t -> Fixtures.setField(t, "terms." + term, field, "")));
            }
            cases.add(ctl("term " + term + ".value string", t -> Fixtures.setField(t, "terms." + term, "value", "value = \"1\"")));
            cases.add(ctl("term " + term + ".value float", t -> Fixtures.setField(t, "terms." + term, "value", "value = 1.5")));
            cases.add(ctl("term " + term + ".value bool", t -> Fixtures.setField(t, "terms." + term, "value", "value = true")));
            cases.add(ctl("term " + term + ".value negative", t -> Fixtures.setField(t, "terms." + term, "value", "value = -1")));
            cases.add(ctl("term " + term + ".value over int64", t -> Fixtures.setField(t, "terms." + term, "value", "value = 9223372036854775808")));
            cases.add(ctl("term " + term + ".provisional string", t -> Fixtures.setField(t, "terms." + term, "provisional", "provisional = \"true\"")));
            cases.add(ctl("term " + term + ".measured_in int", t -> Fixtures.setField(t, "terms." + term, "measured_in", "measured_in = 3")));
            cases.add(ctl("term " + term + ".basis int", t -> Fixtures.setField(t, "terms." + term, "basis", "basis = 3")));
        }
        return cases.stream();
    }

    private static String dropAllTerms(String text) {
        var result = text;
        for (var term : Fixtures.TERM_NAMES) {
            result = Fixtures.dropBlock(result, "terms." + term);
        }
        return result;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schemaCases")
    void schemaViolation_isRefused83TermsSchema_byEveryFileReader(Case schemaCase, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", schemaCase.text());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : FILE_READERS) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-schema", schemaCase + " / " + command);
        }
    }

    static Stream<Case> parseCases() {
        return Stream.of(new Case("not toml", "this is not toml at all\n"),
                         new Case("unterminated string", "schema = 1\nhost = \"cloudbb-10\n"),
                         new Case("duplicate key", Fixtures.CONTROLLER.replace("schema = 1\n", "schema = 1\nschema = 1\n")),
                         new Case("duplicate table", Fixtures.CONTROLLER + "\n[drift]\nmin_free_kbytes = 1\n"),
                         new Case("truncated mid-string", Fixtures.CONTROLLER.substring(0, Fixtures.CONTROLLER.indexOf("D585 guess") + 4)),
                         new Case("json", "{\"schema\": 1}\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("parseCases")
    void unparsableFile_isRefused83TermsParse_byEveryFileReader(Case parseCase, @TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", parseCase.text());
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        for (var command : FILE_READERS) {
            Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-parse", parseCase + " / " + command);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"check", "get L", "get disk_floor", "derive q"})
    void invalidUtf8_isRefused83TermsParse(String command, @TempDir Path dir) throws IOException {
        var terms = dir.resolve("terms");
        Files.write(terms, new byte[]{'s', 'c', 'h', 'e', 'm', 'a', ' ', '=', ' ', '1', '\n', (byte) 0xff, (byte) 0xfe, '\n'});
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run(command, terms, meminfo), 83, "terms-parse", command);
    }

    /// C-T1-PATH enforcer: a host without a terms file (the bare call form's /etc/temper/terms, here the --terms-file seam)
    /// is refused 83 terms-absent, not terms-parse: the file is not malformed, it is missing.
    @ParameterizedTest
    @ValueSource(strings = {"check", "get L", "get disk_floor", "derive q"})
    void missingFile_isRefused83TermsAbsent(String command, @TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run(command, dir.resolve("absent"), meminfo), 83, "terms-absent", command);
    }

    /// Only a file that is not there is terms-absent. A path that exists but cannot be read as a file (here a symlink loop,
    /// ELOOP, which fails the same way for every uid; EACCES is the same branch) stays terms-parse.
    @ParameterizedTest
    @ValueSource(strings = {"check", "get L", "get disk_floor", "derive q"})
    void existingButUnreadablePath_staysRefused83TermsParse(String command, @TempDir Path dir) throws IOException {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());
        var loop = dir.resolve("loop");
        Files.createSymbolicLink(loop, loop);

        Asserts.refused(Commands.run(command, loop, meminfo), 83, "terms-parse", command);
    }

    @Test
    void directoryInsteadOfFile_isRefused83TermsParse(@TempDir Path dir) {
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(Commands.run("check", dir, meminfo), 83, "terms-parse", "directory");
    }

    @Test
    void schemaMismatch_isNeverAcceptedByGet_evenForAnUnrelatedTerm(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.replace(Fixtures.CONTROLLER, "schema = 1", "schema = 2"));

        Asserts.refused(Commands.run("get memtotal", terms, dir), 83, "terms-schema", "get memtotal on schema 2");
        assertThat(TermsProgram.run("schema").stdout()).isEqualTo("1\n");
    }
}

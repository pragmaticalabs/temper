package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;

import static org.assertj.core.api.Assertions.assertThat;

/// L1 (C-V214D): the result file is the contract of EVERY exit of `temper wait` given `--result`, those that end before the
/// engine runs included: a missing `TEMPER_URL` (30), a missing `TEMPER_KEY` (31) and every argument error. Driven through
/// `Main.run`, the entry the shim execs, with the production wiring.
class WaitRefusalsLeaveResultFileTest {
    private static final Map<String, String> BOTH = Map.of("TEMPER_URL", "http://127.0.0.1:1", "TEMPER_KEY", "k");

    @TempDir
    Path dir;

    private Cli.Answer run(Map<String, String> environment, String... args) {
        return Main.run(List.of(args), environment::get);
    }

    private WaitResult resultOf(String name) throws Exception {
        assertThat(dir.resolve(name)).as("the result file").exists();
        return ProtocolJson.mapper().readString(Files.readString(dir.resolve(name)), WaitResult.class).unwrap();
    }

    @Test
    void missingKey_exits31_andTheResultFileHoldsCode31() throws Exception {
        var answer = run(Map.of("TEMPER_URL", "http://127.0.0.1:1"), "wait", "ticket:t00000000000", "--deadline", "1", "--result", dir.resolve("r.json").toString());

        assertThat(answer.code()).isEqualTo(31);
        assertThat(resultOf("r.json").code()).isEqualTo(31);
        assertThat(resultOf("r.json").outcome().text()).isEqualTo("auth");
    }

    @Test
    void missingUrl_exits30_andTheResultFileHoldsCode30() throws Exception {
        var answer = run(Map.of(), "wait", "ticket:t00000000000", "--deadline", "1", "--result", dir.resolve("r.json").toString());

        assertThat(answer.code()).isEqualTo(30);
        assertThat(resultOf("r.json").code()).isEqualTo(30);
        assertThat(resultOf("r.json").outcome().text()).isEqualTo("usage");
    }

    @Test
    void everyArgumentError_exits30_andLeavesAResultOfCode30() throws Exception {
        var result = dir.resolve("r.json").toString();
        var bad = List.of(List.of("wait", "ticket:t00000000000", "--result", result),
                          List.of("wait", "--deadline", "1", "--result", result),
                          List.of("wait", "pr:5", "--deadline", "1", "--result", result),
                          List.of("wait", "ticket:t00000000000", "--deadline", "0", "--result", result),
                          List.of("wait", "ticket:t00000000000", "--deadline", "1", "--unreach", "0", "--result", result),
                          List.of("wait", "ticket:t00000000000", "--deadline", "1", "--bogus", "--result", result),
                          List.of("wait", "ticket:..", "--deadline", "1", "--result", result));

        for (var args : bad) {
            Files.deleteIfExists(dir.resolve("r.json"));
            assertThat(Main.run(args, BOTH::get).code()).as(args.toString()).isEqualTo(30);
            assertThat(resultOf("r.json").code()).as(args.toString()).isEqualTo(30);
        }
    }

    @Test
    void withoutResult_noFileIsWritten_andTheExitIsUnchanged() throws Exception {
        var answer = run(Map.of("TEMPER_URL", "http://127.0.0.1:1"), "wait", "ticket:t00000000000", "--deadline", "1");

        assertThat(answer.code()).isEqualTo(31);
        try (var names = Files.list(dir)) {
            assertThat(names.toList()).isEmpty();
        }
    }

    @Test
    void anUnwritableResult_keepsTheRefusalsCode_andSaysTheFileWasNotWritten() throws Exception {
        var blocked = dir.resolve("file-not-dir");

        Files.writeString(blocked, "x");

        var answer = run(Map.of("TEMPER_URL", "http://127.0.0.1:1"), "wait", "ticket:t00000000000", "--deadline", "1", "--result", blocked.resolve("r.json").toString());

        assertThat(answer.code()).isEqualTo(31);
        assertThat(answer.err()).contains("TEMPER_KEY").contains("result file not written");
    }

    @Test
    void aRepeatedResultFlag_isRefusedWithCode30_namingTheFlag_andLeavesAResultOfCode30AtTheLastPath() throws Exception {
        var first = dir.resolve("first.json").toString();
        var last = dir.resolve("last.json").toString();
        var answer = Main.run(List.of("wait", "ticket:t00000000000", "--deadline", "1", "--result", first, "--result", last), BOTH::get);

        assertThat(answer.code()).isEqualTo(30);
        assertThat(answer.err()).contains("--result").contains("more than once");
        assertThat(dir.resolve("first.json")).doesNotExist();
        assertThat(resultOf("last.json").code()).isEqualTo(30);
    }
}

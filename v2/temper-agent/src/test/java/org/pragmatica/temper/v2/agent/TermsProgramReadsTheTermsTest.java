package org.pragmatica.temper.v2.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.TermsProgram;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.lang.Result.success;

/// The terms the agent decides by come from `temper-terms`, the one program that turns the terms file into numbers (never a second
/// parser): `get A | arc_cap | reserve | disk_floor` as an argument vector, one integer each, and the sha-256 of `/etc/temper/terms` as
/// the poll's `terms_sha256`. A refusal, a text that is not one integer, or an absent file is a failure, never a default.
class TermsProgramReadsTheTermsTest {
    private static final String TERMS_PATH = "/etc/temper/terms";

    private static FakeHost host(Path root) {
        return FakeHost.under(root).file(TERMS_PATH, "terms-body\n");
    }

    private static CommandRunner answering(List<List<String>> calls, int exit, String output) {
        return argv -> {
            calls.add(argv);
            return success(CommandOutput.commandOutput(exit, output));
        };
    }

    @Test
    void readsTheFourTermsByGetAndTheFileHash(@TempDir Path root) {
        var calls = new ArrayList<List<String>>();
        var runner = (CommandRunner) argv -> {
            calls.add(argv);
            return success(CommandOutput.commandOutput(0, switch (argv.get(2)) {
                case "A" -> "1610625081\n";
                case "arc_cap" -> "4294967296\n";
                case "reserve" -> "2214592512\n";
                default -> "53687091200\n";
            }));
        };

        var terms = TermsProgram.termsProgram(runner, host(root).files(), "/work").read().unwrap();

        assertThat(calls).containsExactlyInAnyOrder(List.of("temper-terms", "get", "A"),
                                                    List.of("temper-terms", "get", "arc_cap"),
                                                    List.of("temper-terms", "get", "reserve"),
                                                    List.of("temper-terms", "get", "disk_floor"));
        assertThat(terms.a()).isEqualTo(1610625081L);
        assertThat(terms.guard().arcCap()).isEqualTo(4294967296L);
        assertThat(terms.guard().reserve()).isEqualTo(2214592512L);
        assertThat(terms.guard().diskFloor()).isEqualTo(53687091200L);
        assertThat(terms.guard().overlap()).isEqualTo(Option.none());
        assertThat(terms.guard().workspace()).isEqualTo("/work");
        assertThat(terms.sha256()).isEqualTo("3da46dba8ac6ecb5133b305e9207ea28778b9fb796153dd74b1debae3237af46");
    }

    @Test
    void aRefusingProgram_isAFailure(@TempDir Path root) {
        assertThat(TermsProgram.termsProgram(answering(new ArrayList<>(), 83, "temper-terms: refused terms-absent\n"), host(root).files(), "/work")
                               .read()
                               .isFailure()).isTrue();
    }

    @Test
    void outputThatIsNotExactlyOneInteger_isAFailure(@TempDir Path root) {
        for (var output : List.of("12abc\n", "12\n34\n", "\n", "-5\n", "12")) {
            assertThat(TermsProgram.termsProgram(answering(new ArrayList<>(), 0, output), host(root).files(), "/work").read().isFailure())
                    .as(output)
                    .isTrue();
        }
    }

    @Test
    void anAbsentTermsFile_isAFailure(@TempDir Path root) {
        assertThat(TermsProgram.termsProgram(answering(new ArrayList<>(), 0, "5\n"), FakeHost.under(root).files(), "/work").read().isFailure()).isTrue();
    }

    @Test
    void aProgramThatCannotBeStarted_isAFailure(@TempDir Path root) {
        CommandRunner broken = _ -> Result.<CommandOutput> failure(org.pragmatica.lang.utils.Causes.cause("no such program"));

        assertThat(TermsProgram.termsProgram(broken, host(root).files(), "/work").read().isFailure()).isTrue();
    }
}

package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.adapter.TermsProgram;
import org.pragmatica.temper.v2.terms.TermsClient;

import static org.assertj.core.api.Assertions.assertThat;

/// The terms the agent decides by come from `temper-terms` through `TermsClient`, the one Java code that runs it (never a second
/// parser, never a second hasher): `get A | arc_cap | reserve | disk_floor`, one integer each, and `sha256` for the poll's
/// `terms_sha256`. A refusal, a text that is not one integer, a digest that is not 64 hex characters or an absent program is a
/// failure, never a default. The client's program is `$HOME/.temper/agent/temper-terms`, so the test points `user.home` at a
/// directory holding a script that follows the program's command line contract and logs what it was asked.
class TermsProgramReadsTheTermsTest {
    private static final String DIGEST = "3da46dba8ac6ecb5133b305e9207ea28778b9fb796153dd74b1debae3237af46";
    private String home;

    @BeforeEach
    void rememberHome() {
        home = System.getProperty("user.home");
    }

    @AfterEach
    void restoreHome() {
        System.setProperty("user.home", home);
    }

    private static TermsProgram installed(Path root, String body) throws IOException {
        var program = root.resolve(".temper/agent/temper-terms");

        Files.createDirectories(program.getParent());
        Files.writeString(program, "#!/bin/sh\necho \"$*\" >> " + root.resolve("calls.log") + "\n" + body);
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        System.setProperty("user.home", root.toString());
        return TermsProgram.termsProgram(TermsClient.installed(), "/work");
    }

    private static String answering(String a, String digest) {
        return "case \"$1 $2\" in\n"
               + "  \"get A\") echo " + a + ";;\n"
               + "  \"get arc_cap\") echo 4294967296;;\n"
               + "  \"get reserve\") echo 2214592512;;\n"
               + "  \"get disk_floor\") echo 53687091200;;\n"
               + "  \"sha256 \") echo " + digest + ";;\n"
               + "  *) exit 64;;\n"
               + "esac\n";
    }

    @Test
    void readsTheFourTermsByGetAndTheFileHashByTheVerb(@TempDir Path root) throws IOException {
        var terms = installed(root, answering("1610625081", DIGEST)).read().unwrap();

        assertThat(Files.readAllLines(root.resolve("calls.log"))).containsExactlyInAnyOrder("get A", "get arc_cap", "get reserve", "get disk_floor", "sha256");
        assertThat(terms.a()).isEqualTo(1610625081L);
        assertThat(terms.guard().arcCap()).isEqualTo(4294967296L);
        assertThat(terms.guard().reserve()).isEqualTo(2214592512L);
        assertThat(terms.guard().diskFloor()).isEqualTo(53687091200L);
        assertThat(terms.guard().overlap()).isEqualTo(Option.none());
        assertThat(terms.guard().workspace()).isEqualTo("/work");
        assertThat(terms.sha256()).isEqualTo(DIGEST);
    }

    @Test
    void aRefusingProgram_isAFailure(@TempDir Path root) throws IOException {
        assertThat(installed(root, "echo 'temper-terms: refused terms-absent' >&2\nexit 83\n").read().isFailure()).isTrue();
    }

    @Test
    void outputThatIsNotExactlyOneInteger_isAFailure(@TempDir Path root) throws IOException {
        for (var output : List.of("12abc", "-5", "")) {
            assertThat(installed(root, answering(output.isEmpty() ? "''" : "'" + output + "'", DIGEST)).read().isFailure()).as(output).isTrue();
        }
    }

    @Test
    void aDigestThatIsNotSixtyFourLowercaseHexCharacters_isAFailure(@TempDir Path root) throws IOException {
        assertThat(installed(root, answering("1610625081", "NOT-A-DIGEST")).read().isFailure()).isTrue();
    }

    @Test
    void anAbsentProgram_isAFailure(@TempDir Path root) {
        System.setProperty("user.home", root.toString());

        assertThat(TermsProgram.termsProgram(TermsClient.installed(), "/work").read().isFailure()).isTrue();
    }
}

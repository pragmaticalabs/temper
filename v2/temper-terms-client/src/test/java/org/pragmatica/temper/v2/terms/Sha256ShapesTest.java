package org.pragmatica.temper.v2.terms;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/// C-WP9-TERMS E3: `termsSha256()` is a value only for exactly `^[0-9a-f]{64}\n$` on exit 0; the program's refusal, or any other
/// output (an integer, upper case, 63 or 65 characters, a prefix, a second line, no newline), is a failure naming `sha256`.
/// There is never a default digest.
class Sha256ShapesTest {
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    static Stream<Arguments> notADigest() {
        return Stream.of(Arguments.of("an integer", "7\n"),
                         Arguments.of("empty", ""),
                         Arguments.of("only a newline", "\n"),
                         Arguments.of("no final newline", DIGEST),
                         Arguments.of("63 characters", DIGEST.substring(1) + "\n"),
                         Arguments.of("65 characters", DIGEST + "0\n"),
                         Arguments.of("upper case", DIGEST.toUpperCase() + "\n"),
                         Arguments.of("one upper case character", "B" + DIGEST.substring(1) + "\n"),
                         Arguments.of("a non-hex letter", "g" + DIGEST.substring(1) + "\n"),
                         Arguments.of("a 0x prefix", "0x" + DIGEST.substring(2) + "\n"),
                         Arguments.of("an algorithm prefix", "sha256:" + DIGEST + "\n"),
                         Arguments.of("a leading space", " " + DIGEST.substring(1) + "\n"),
                         Arguments.of("a trailing space", DIGEST + " \n"),
                         Arguments.of("a carriage return", DIGEST + "\r\n"),
                         Arguments.of("two digests on two lines", DIGEST + "\n" + DIGEST + "\n"),
                         Arguments.of("a blank line after", DIGEST + "\n\n"),
                         Arguments.of("a digest and a file name", DIGEST + "  terms\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("notADigest")
    void exitZero_withOutputThatIsNotOneDigest_isBadOutput_naming_sha256(String name, String output) {
        var fake = FakeTerms.shared();

        fake.behaves(0, output);

        fake.client().termsSha256()
            .onSuccess(value -> fail("a value from output that is not a digest: " + value))
            .onFailure(cause -> assertThat(cause).isInstanceOf(TermsError.BadOutput.class));
        fake.client().termsSha256()
            .onFailure(cause -> assertThat(cause.message()).contains("sha256"));
    }

    @ParameterizedTest(name = "exit {0}")
    @MethodSource("refusals")
    void aRefusal_isCommandFailed_evenWithADigestOnStdout(int exit) {
        var fake = FakeTerms.shared();

        fake.behaves(exit, DIGEST + "\n");

        fake.client().termsSha256()
            .onSuccess(value -> fail("a value from a refusing program: " + value))
            .onFailure(cause -> assertThat(cause).isInstanceOf(TermsError.CommandFailed.class));
        fake.client().termsSha256()
            .onFailure(cause -> assertThat(cause.message()).contains("sha256").contains("exited with " + exit));
    }

    static Stream<Integer> refusals() {
        return Stream.of(1, 82, 83);
    }

    @Test
    void aDigest_isReadAsPrinted_notAConstant() {
        var fake = FakeTerms.shared();

        fake.behaves(0, DIGEST + "\n");

        fake.client().termsSha256()
            .onFailure(cause -> fail(cause.message()))
            .onSuccess(value -> assertThat(value.value()).isEqualTo(DIGEST));
        assertThat(fake.lastArguments()).isEqualTo("sha256");
    }

    @Test
    void anAbsentProgram_failsNotRun_naming_sha256() {
        var client = TermsClient.termsClient(java.nio.file.Path.of("/nonexistent/temper-terms"), Runner::process);

        client.termsSha256()
              .onSuccess(value -> fail("a value from an absent program: " + value))
              .onFailure(cause -> assertThat(cause).isInstanceOf(TermsError.NotRun.class));
    }
}

package org.pragmatica.temper.v2.terms;

import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/// r3 §1 as extended by C-WP9-TERMS: a non-zero exit, or any output not matching `^[0-9]+\n$` (`sha256`: `^[0-9a-f]{64}\n$`, see `Sha256ShapesTest`), is a failure naming the command (and, for a refusal, its
/// exit code). There is never a default. Every shape runs against every command.
class FailureShapesTest {
    /// A program outcome and the failure it must produce.
    record Shape(String name, int exitCode, String output, boolean signal, Class<? extends Cause> failure, String mentions) {
        static Shape exits(int code, String output) {
            return new Shape("exit " + code, code, output, false, TermsError.CommandFailed.class, "exited with " + code);
        }

        static Shape prints(String name, String output, Class<? extends Cause> failure) {
            return new Shape(name, 0, output, false, failure, "");
        }

        static Shape killed() {
            return new Shape("signal", 0, "", true, TermsError.CommandFailed.class, "exited with 137");
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /// Shapes that are a failure for every command, `check` included.
    static Stream<Shape> failuresOfAll() {
        return Stream.of(Shape.exits(82, ""),
                         Shape.exits(83, ""),
                         Shape.exits(82, "5\n"),
                         Shape.exits(1, "5\n"),
                         Shape.killed(),
                         Shape.prints("two numbers on two lines", "1\n2\n", TermsError.BadOutput.class),
                         Shape.prints("two numbers on one line", "1 2\n", TermsError.BadOutput.class),
                         Shape.prints("a binary suffix", "10M\n", TermsError.BadOutput.class),
                         Shape.prints("a spaced unit", "10 MiB\n", TermsError.BadOutput.class),
                         Shape.prints("a negative", "-5\n", TermsError.BadOutput.class),
                         Shape.prints("a plus sign", "+5\n", TermsError.BadOutput.class),
                         Shape.prints("a hex number", "0x10\n", TermsError.BadOutput.class),
                         Shape.prints("a fraction", "5.5\n", TermsError.BadOutput.class),
                         Shape.prints("a leading space", " 5\n", TermsError.BadOutput.class),
                         Shape.prints("a trailing space", "5 \n", TermsError.BadOutput.class),
                         Shape.prints("a key=value", "total=5\n", TermsError.BadOutput.class),
                         Shape.prints("a blank line after", "5\n\n", TermsError.BadOutput.class),
                         Shape.prints("a carriage return", "5\r\n", TermsError.BadOutput.class));
    }

    /// Shapes that are a failure for every command that prints a number (`check` prints nothing, so these are not its failures:
    /// its own shapes are below).
    static Stream<Shape> failuresOfNumbers() {
        return Stream.of(Shape.prints("empty output", "", TermsError.BadOutput.class),
                         Shape.prints("no final newline", "5", TermsError.BadOutput.class),
                         Shape.prints("only a newline", "\n", TermsError.BadOutput.class),
                         Shape.prints("a number beyond a long", "9223372036854775808\n", TermsError.OutOfRange.class));
    }

    static Stream<Arguments> everyCommandAndShape() {
        return Commands.all().stream().flatMap(command -> failuresOfAll().map(shape -> Arguments.of(command, shape)));
    }

    static Stream<Arguments> everyNumberCommandAndShape() {
        return Commands.all().stream()
                       .filter(Commands::printsInteger)
                       .flatMap(command -> failuresOfNumbers().map(shape -> Arguments.of(command, shape)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("everyCommandAndShape")
    void anyCommand_failsNamingItself_onThisShape(Commands command, Shape shape) {
        assertFailsAs(command, shape);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("everyNumberCommandAndShape")
    void aNumberCommand_failsNamingItself_onThisShape(Commands command, Shape shape) {
        assertFailsAs(command, shape);
    }

    @Test
    void check_printsNothingAndExitsZero_isTheOnlySuccess() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "");

        fake.client().check()
            .onFailure(cause -> fail(cause.message()));
    }

    @Test
    void check_printingAnything_isAFailure() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "0\n");

        assertThat(fake.client().check().isFailure()).isTrue();
        fake.behaves(0, "\n");
        assertThat(fake.client().check().isFailure()).isTrue();
    }

    @Test
    void leadingZeros_areDigits_andReadAsTheNumber() {
        var fake = FakeTerms.shared();

        fake.behaves(0, "007\n");

        fake.client().memtotal()
            .onFailure(cause -> fail(cause.message()))
            .onSuccess(bytes -> assertThat(bytes).isEqualTo(new Bytes(7)));
    }

    @Test
    void largestLong_isAccepted() {
        var fake = FakeTerms.shared();

        fake.behaves(0, Long.MAX_VALUE + "\n");

        fake.client().memtotal()
            .onFailure(cause -> fail(cause.message()))
            .onSuccess(bytes -> assertThat(bytes.value()).isEqualTo(Long.MAX_VALUE));
    }

    @ParameterizedTest
    @MethodSource("everyCommand")
    void theProgramAbsent_failsNamingTheCommand(Commands command) {
        var client = TermsClient.termsClient(Path.of("/nonexistent/temper-terms"), Runner::process);
        var result = command.call(client);

        assertThat(result.isFailure()).isTrue();
        result.onSuccess(value -> fail("a value from an absent program: " + value))
              .onFailure(cause -> assertThat(cause).isInstanceOf(TermsError.NotRun.class));
        result.onFailure(cause -> assertThat(cause.message()).contains(command.arguments()));
    }

    static Stream<Commands> everyCommand() {
        return Commands.all().stream();
    }

    private static void assertFailsAs(Commands command, Shape shape) {
        var fake = FakeTerms.shared();

        fake.behaves(shape.exitCode(), shape.output());
        if (shape.signal()) {
            fake.killedBySignal();
        }

        Result<?> result = command.call(fake.client());

        result.onSuccess(value -> fail("a value from a failing program: " + value))
              .onFailure(cause -> assertThat(cause).isInstanceOf(shape.failure()));
        result.onFailure(cause -> assertThat(cause.message()).contains(command.arguments()).contains(shape.mentions()));
    }
}

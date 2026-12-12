package org.pragmatica.temper.v2.terms;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pragmatica.lang.Result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/// r3 §1 as extended by C-WP9-TERMS: every command has one method, passes exactly its arguments, and returns the typed value of what it printed.
class CommandTableTest {
    static Stream<Commands> commands() {
        return Commands.all().stream();
    }

    @ParameterizedTest
    @MethodSource("commands")
    void command_passesItsArguments_andReturnsTheTypedValue(Commands command) {
        var fake = FakeTerms.shared();

        fake.behaves(0, command.printedSeven());

        command.call(fake.client())
               .onFailure(cause -> fail(cause.message()))
               .onSuccess(value -> assertThat(value).isEqualTo(command.seven()));
        assertThat(fake.lastArguments()).isEqualTo(command.arguments());
    }

    static Stream<Commands> numberCommands() {
        return Commands.all().stream().filter(Commands::printsInteger);
    }

    @ParameterizedTest
    @MethodSource("numberCommands")
    void command_readsTheNumberItIsGiven_notAConstant(Commands command) {
        var fake = FakeTerms.shared();

        fake.behaves(0, "1234567890123\n");

        command.call(fake.client())
               .onFailure(cause -> fail(cause.message()))
               .onSuccess(value -> assertThat(value).isNotEqualTo(command.seven()));
    }

    @Test
    void table_hasOneRowPerCommandMethod_andNoCommandIsListedTwice() {
        var methods = Arrays.stream(TermsClient.class.getDeclaredMethods())
                            .filter(method -> Modifier.isPublic(method.getModifiers()))
                            .filter(method -> method.getReturnType() == Result.class)
                            .map(Method::getName)
                            .sorted()
                            .toList();
        var rows = Commands.all().stream().map(Commands::method).sorted().toList();
        var arguments = Commands.all().stream().map(Commands::arguments).distinct().toList();

        assertThat(rows).isEqualTo(methods);
        assertThat(arguments).hasSameSizeAs(rows);
    }

    @Test
    void table_isTheR3Section1CommandSetPlusDiskFloorAndSha256() {
        var get = List.of("memtotal", "L", "t_L", "S", "S_min", "C", "P", "A", "m_ppm", "arc_cap", "reserve", "watermark",
                          "min_free_kbytes", "watermark_scale_factor", "disk_floor", "overlap");
        var expected = Stream.of(get.stream().map(term -> "get " + term),
                                 Stream.of("derive q", "derive bmax", "derive h_nominal", "derive headroom_base"),
                                 Stream.of("derive agent memory_max", "derive agent xmx"),
                                 Stream.of("derive temperd memory_max", "derive temperd memory_min", "derive temperd xmx"),
                                 Stream.of("live total", "live free", "live kreclaimable"),
                                 Stream.of("check", "schema", "sha256"))
                             .flatMap(stream -> stream)
                             .sorted()
                             .toList();

        assertThat(Commands.all().stream().map(Commands::arguments).sorted().toList()).isEqualTo(expected);
    }
}

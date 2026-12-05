package org.pragmatica.temper.v2.cli.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.lang.Contract;
import org.pragmatica.lang.TerminalOperation;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Cli;

import static org.pragmatica.lang.Unit.unit;


/// The process entry the shim `exec`s: run the pure CLI, print its two texts, exit with its code.
public sealed interface Main {
    @Contract
    static void main(String[] args) {
        finish(Cli.run(List.of(args),
                       () -> GateConfig.load(Path.of(System.getProperty("user.home")),
                                             System.getenv())));
    }

    @TerminalOperation
    private static Unit finish(Cli.Answer answer) {
        System.out.print(answer.out());
        System.err.print(answer.err());
        System.out.flush();
        System.exit(answer.code());

        return unit();
    }

    record unused() implements Main {}
}

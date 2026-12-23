package org.pragmatica.temper.v2.cli.adapter;

import java.util.List;
import java.util.function.Function;

import org.pragmatica.lang.Contract;
import org.pragmatica.lang.TerminalOperation;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.Cli;

import static org.pragmatica.lang.Unit.unit;


/// The process entry the shim `exec`s: run the pure CLI, print its two texts, exit with its code.
public sealed interface Main {
    @Contract
    static void main(String[] args) {
        finish(run(List.of(args), System::getenv));
    }

    /// The whole process minus the exit: the arguments and the environment in, the answer out. The production wiring is here, so
    /// a test drives the same entry the shim `exec`s.
    static Cli.Answer run(List<String> args, Function<String, String> environment) {
        return Cli.run(args, Wiring.environment(environment), Wiring.fallback(), Wiring.proofs());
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

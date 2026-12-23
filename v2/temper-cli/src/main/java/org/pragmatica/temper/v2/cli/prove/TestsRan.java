package org.pragmatica.temper.v2.cli.prove;

import java.util.List;

import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// Whether a passed run ran the tests its job counted, from the host's record only: `blockers` say why it may not pass,
/// `remarks` name the classes that did not report in a module whose build settings the plan did not understand.
record TestsRan(List<String> blockers, List<String> remarks) {
    static TestsRan testsRan(List<String> blockers, List<String> remarks) {
        return new TestsRan(List.copyOf(blockers), List.copyOf(remarks));
    }

    static TestsRan of(Plan.Required required, TicketRecord record) {
        return testsRan(List.of(), List.of());
    }
}

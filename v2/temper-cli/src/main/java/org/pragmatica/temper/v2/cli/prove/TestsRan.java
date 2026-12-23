package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.record.FindingsAbsent;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;


/// Whether a passed run ran the tests its job counted, from the host's record only: `blockers` say why it may not pass,
/// `remarks` name the classes that did not report in a module whose build settings the plan did not understand.
///
/// The host reads every report before it cuts the archive, so a cut of the archived `reports.xml` blocks nothing. A record
/// without `findings_absent` states complete counts and a complete class list. With it, nothing in them is taken as complete:
/// no job passes on that record, also one that counts no class.
record TestsRan(List<String> blockers, List<String> remarks) {
    static TestsRan testsRan(List<String> blockers, List<String> remarks) {
        return new TestsRan(List.copyOf(blockers), List.copyOf(remarks));
    }

    static boolean counts(Plan.Required required) {
        return required.counted()
                       .values()
                       .stream()
                       .anyMatch(classes -> !classes.isEmpty());
    }

    static TestsRan of(Plan.Required required, TicketRecord record) {
        return record.findingsAbsent()
                     .map(TestsRan::notRead)
                     .or(() -> read(required, record));
    }

    private static TestsRan notRead(FindingsAbsent absent) {
        return testsRan(List.of("the findings were not read: " + absent.reason()),
                        List.of());
    }

    private static TestsRan read(Plan.Required required, TicketRecord record) {
        var manifest = record.manifest();
        var absent = counts(required) && manifest.expected().isEmpty() && manifest.reported().isEmpty();
        var silent = absent
                     ? List.<Map.Entry<String, String>> of()
                     : silent(required, record);
        var blockers = Stream.of(named(absent, "no manifest").stream(),
                                 idle(required, record),
                                 silent.stream()
                                       .filter(missing -> !required.unread()
                                                                   .contains(missing.getKey()))
                                       .map(Map.Entry::getValue))
                             .flatMap(found -> found);
        var remarks = silent.stream()
                            .filter(missing -> required.unread()
                                                       .contains(missing.getKey()))
                            .map(Map.Entry::getValue);

        return testsRan(blockers.toList(), remarks.toList());
    }

    private static List<String> named(boolean applies, String blocker) {
        return applies
               ? List.of(blocker)
               : List.of();
    }

    /// The modules with counted classes in which no test ran.
    private static Stream<String> idle(Plan.Required required, TicketRecord record) {
        return required.counted()
                       .entrySet()
                       .stream()
                       .filter(module -> !module.getValue()
                                                .isEmpty())
                       .map(Map.Entry::getKey)
                       .map(TestsRan::reportedAs)
                       .filter(module -> ran(record, module) < 1)
                       .map(module -> module + " ran no test");
    }

    private static String reportedAs(String module) {
        return module.isEmpty()
               ? "."
               : module;
    }

    private static long ran(TicketRecord record, String module) {
        return record.summary()
                     .modules()
                     .stream()
                     .filter(count -> count.module()
                                           .equals(module))
                     .mapToLong(count -> count.testcases() - count.skipped())
                     .sum();
    }

    /// The counted classes that did not report, each with its module.
    private static List<Map.Entry<String, String>> silent(Plan.Required required, TicketRecord record) {
        return required.counted()
                       .entrySet()
                       .stream()
                       .flatMap(module -> module.getValue()
                                                .stream()
                                                .filter(name -> !reported(record, name))
                                                .map(name -> Map.entry(module.getKey(),
                                                                       name)))
                       .toList();
    }

    private static boolean reported(TicketRecord record, String name) {
        var reported = record.manifest().reported();

        return reported.contains(name) || reported.stream()
                                                  .anyMatch(other -> other.startsWith(name + "$"));
    }
}

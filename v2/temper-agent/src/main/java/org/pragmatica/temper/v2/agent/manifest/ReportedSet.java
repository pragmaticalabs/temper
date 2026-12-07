package org.pragmatica.temper.v2.agent.manifest;

import java.util.HashSet;
import java.util.List;
import java.util.Set;


/// The classes a run reported (VR3, I3, I4). A report with no `<testcase>` reports nothing (G3). An expected class is
/// reported when a report carries its binary name, its report file is `TEST-<name>.xml`, the report is named after its
/// outer class (surefire files a nested class under it), or a nested `<name>$*` class of it reported. A report no
/// expectation claims stays in the set under its own name, so the set difference on the other side is the drift.
public sealed interface ReportedSet {
    static Set<String> reported(Set<String> expected, List<ReportedClass> observed) {
        var counted = observed.stream().filter(report -> report.testcases() > 0).toList();
        var result = new HashSet<String>();

        expected.stream()
                .filter(name -> counted.stream()
                                       .anyMatch(report -> satisfies(report, name)))
                .forEach(result::add);
        counted.stream()
               .filter(report -> expected.stream()
                                         .noneMatch(name -> satisfies(report, name)))
               .map(ReportedClass::className)
               .forEach(result::add);

        return result;
    }

    private static boolean satisfies(ReportedClass report, String expected) {
        return namedAs(report, expected) || filedAs(report, expected) || underOuter(report, expected) || nestedIn(report,
                                                                                                                  expected);
    }

    private static boolean namedAs(ReportedClass report, String expected) {
        return report.className()
                     .equals(expected);
    }

    private static boolean filedAs(ReportedClass report, String expected) {
        return report.reportFile()
                     .equals("TEST-" + expected + ".xml");
    }

    private static boolean underOuter(ReportedClass report, String expected) {
        return report.className()
                     .equals(outer(expected));
    }

    private static boolean nestedIn(ReportedClass report, String expected) {
        return report.className()
                     .startsWith(expected + "$");
    }

    private static String outer(String name) {
        var nested = name.indexOf('$');

        return nested < 0
               ? name
               : name.substring(0, nested);
    }

    record unused() implements ReportedSet {}
}

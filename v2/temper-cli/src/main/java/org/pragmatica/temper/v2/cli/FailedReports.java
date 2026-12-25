package org.pragmatica.temper.v2.cli;

import java.util.Arrays;
import java.util.stream.Collectors;


/// The failed test reports of an archive's `reports.xml` (#583), printed whole with the output of their classes: `=== <path>`, then the report.
/// The document is read as text, not as XML, because the archive's bound may have cut its end; the last report printed is then the cut one, and
/// the note on stderr says so. A report counts as failed by the agent's own test: it holds `<failure` or `<error`. MARKED GUESS: a class
/// whose captured output holds a line starting with `<report path="` is printed as two; the first keeps the failure.
sealed interface FailedReports {
    String BOUNDARY = "(?m)^<report path=\"";
    String OPENED = "\">\n";
    String CLOSED = "\n</report>\n";
    String WHOLE = "</reports>\n";
    String NONE = "no failed test report is kept for this ticket\n";

    String CUT = "the kept reports were cut to the archive's bound: the last report may be incomplete and later ones are missing\n";

    static Cli.Answer answer(String document) {
        var reports = Arrays.stream(document.split(BOUNDARY))
                            .skip(1)
                            .filter(FailedReports::failed)
                            .map(FailedReports::printed)
                            .collect(Collectors.joining());

        return Cli.Answer.answer(0,
                                 reports,
                                 (reports.isEmpty()
                                  ? NONE
                                  : "") + (whole(document)
                                           ? ""
                                           : CUT));
    }

    /// A run that left no report has an empty document, which lost nothing.
    private static boolean whole(String document) {
        return document.isEmpty() || document.endsWith(WHOLE);
    }

    private static boolean failed(String report) {
        return report.contains("<failure") || report.contains("<error");
    }

    private static String printed(String report) {
        var end = report.lastIndexOf(CLOSED);
        var kept = end < 0
                   ? report
                   : report.substring(0, end);

        return "=== " + kept.replaceFirst(OPENED, "\n") + "\n";
    }

    record unused() implements FailedReports {}
}

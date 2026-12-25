package org.pragmatica.temper.v2.cli;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;


/// The failed test reports of an archive's `reports.xml` (#583), printed whole with the output of their classes: `=== <path>`, then the report.
/// The document is read as text, not as XML, because the archive's bound may have cut its end; the last report printed is then the cut one, and
/// the note on stderr says so. A report counts as failed by the agent's own test: it holds `<failure` or `<error`; one the agent kept only the
/// start and end of (`cut="N"`) failed too. The dumps of crashed test JVMs follow the failed reports. MARKED GUESS: a class
/// whose captured output holds a line starting with `<report path="` is printed as two; the first keeps the failure. Control characters of
/// the output other than a line's end and a tab are printed as their code (`\\u001b`), so a test's output cannot steer the reader's terminal.
sealed interface FailedReports {
    String BOUNDARY = "(?m)^<(?=(?:report|dump) path=\")";
    String OPENED = "(?:report|dump) path=\"([^\"]*)\"(?: cut=\"\\d+\")?>\n";
    String CUT_REPORT = "report path=\"[^\"]*\" cut=\"";
    String DUMP = "dump path=\"";
    String CLOSED = "\n</report>\n";
    String DUMP_CLOSED = "\n</dump>\n";
    Pattern CONTROL = Pattern.compile("[\\x00-\\x08\\x0B-\\x1F\\x7F-\\x9F]");
    String WHOLE = "</reports>\n";
    String NONE = "no failed test report is kept for this ticket\n";

    String CUT = "the kept reports were cut to the archive's bound: the last report may be incomplete and later ones are missing\n";

    static Cli.Answer answer(String document) {
        var reports = Arrays.stream(document.split(BOUNDARY))
                            .skip(1)
                            .filter(FailedReports::failed)
                            .map(FailedReports::printed)
                            .map(FailedReports::visible)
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
        return report.startsWith(DUMP) || report.contains("<failure") || report.contains("<error") || Pattern.compile(CUT_REPORT)
                                                                                                             .matcher(report)
                                                                                                             .lookingAt();
    }

    private static String visible(String text) {
        return CONTROL.matcher(text).replaceAll(found -> "\\\\u%04x".formatted((int) found.group().charAt(0)));
    }

    private static String printed(String report) {
        var dump = report.startsWith(DUMP);
        var end = report.lastIndexOf(dump
                                     ? DUMP_CLOSED
                                     : CLOSED);
        var kept = end < 0
                   ? report
                   : report.substring(0, end);
        var text = "=== " + kept.replaceFirst(OPENED, "$1\n") + "\n";

        return dump
               ? text.replace("&lt;", "<")
                     .replace("&quot;", "\"")
                     .replace("&amp;", "&")
               : text;
    }

    record unused() implements FailedReports {}
}

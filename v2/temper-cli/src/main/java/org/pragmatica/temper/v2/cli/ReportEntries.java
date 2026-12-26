package org.pragmatica.temper.v2.cli;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.pragmatica.lang.Option;


/// The report files a `reports.xml` holds: `<report path="...">`, the file's bytes as written (less its XML declaration), `</report>`.
/// Dumps are not reports and are left out. An entry is whole when the seal did not shorten it (`cut="N"`), it is closed and its
/// text ends as a test suite does. The document is split as text, so a suite whose captured output holds the closing line of an
/// entry followed by the opening of another is taken apart there: the first part then does not end as a suite and is not whole.
sealed interface ReportEntries {
    Pattern BOUNDARY = Pattern.compile("(?<=\n</report>\n|\n</dump>\n)(?=<(?:report|dump) path=\"|<[^>\n]*\\z)");
    Pattern OPENING = Pattern.compile("<report path=\"([^\"]*)\"( cut=\"\\d+\")?>\n");
    String ROOT_OPENED = "<reports>\n";
    String ROOT_CLOSED = "</reports>\n";
    String CLOSED = "\n</report>\n";
    String SUITE_CLOSED = "</testsuite>";
    String DUMP = "<dump ";

    /// One report: its workspace path (none when the document ends inside its opening line), its text, and whether it is whole.
    record Entry(Option<String> path, String content, boolean whole) {
        static Entry entry(Option<String> path, String content, boolean whole) {
            return new Entry(path, content, whole);
        }
    }

    static List<Entry> entries(String document) {
        return Arrays.stream(BOUNDARY.split(body(document)))
                     .filter(chunk -> !chunk.isEmpty() && !chunk.startsWith(DUMP))
                     .map(ReportEntries::entry)
                     .toList();
    }

    private static String body(String document) {
        var opened = document.startsWith(ROOT_OPENED)
                     ? document.substring(ROOT_OPENED.length())
                     : document;

        return opened.endsWith(ROOT_CLOSED)
               ? opened.substring(0, opened.length() - ROOT_CLOSED.length())
               : opened;
    }

    private static Entry entry(String chunk) {
        var opening = OPENING.matcher(chunk);

        return opening.lookingAt()
               ? opened(chunk, opening)
               : Entry.entry(Option.none(), "", false);
    }

    private static Entry opened(String chunk, Matcher opening) {
        var closed = chunk.endsWith(CLOSED);
        var content = chunk.substring(opening.end(),
                                      closed
                                      ? Math.max(opening.end(),
                                                 chunk.length() - CLOSED.length())
                                      : chunk.length());
        var whole = closed && opening.group(2) == null && content.stripTrailing()
                                                                 .endsWith(SUITE_CLOSED);

        return Entry.entry(Option.some(unescaped(opening.group(1))),
                           content,
                           whole);
    }

    private static String unescaped(String text) {
        return text.replace("&lt;", "<")
                   .replace("&quot;", "\"")
                   .replace("&amp;", "&");
    }

    record unused() implements ReportEntries {}
}

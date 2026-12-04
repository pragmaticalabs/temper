package org.pragmatica.temper.v2.agent.adapter;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.manifest.ReportedClass;
import org.pragmatica.temper.v2.agent.seam.HostError.Malformed;

import static org.pragmatica.lang.Option.option;
import static org.pragmatica.lang.Result.success;


/// The reports a run left under `root`, one [ReportedClass] per report file (the input of ReportedSet): the file's name, the
/// `classname` of its first testcase (none for a report without one) and the number of its testcases. A report that cannot be
/// read fails the whole read: a missing report is never made up from an unreadable one.
public sealed interface ReportedClasses {
    String TESTCASE = "testcase";
    String CLASSNAME = "classname";

    static Result<List<ReportedClass>> read(Path root) {
        return ReportCounter.reports(root).flatMap(reports -> Result.allOf(reports.stream()
                                                                                  .map(ReportedClasses::reportedClass)
                                                                                  .toList()));
    }

    private static Result<ReportedClass> reportedClass(Path report) {
        return Result.lift(thrown -> ReportCounter.failed(report, thrown),
                           () -> Files.newInputStream(report))
                     .flatMap(stream -> closing(stream,
                                                scanned(report, stream),
                                                report));
    }

    private static Result<ReportedClass> closing(InputStream stream, Result<ReportedClass> scanned, Path report) {
        var closed = Result.lift(thrown -> ReportCounter.failed(report, thrown), stream::close);

        return scanned.flatMap(found -> closed.map(_ -> found));
    }

    private static Result<ReportedClass> scanned(Path report, InputStream stream) {
        return Result.lift(thrown -> ReportCounter.failed(report, thrown),
                           () -> ReportCounter.factory().createXMLStreamReader(stream))
                     .flatMap(reader -> drained(reader, report));
    }

    private static Result<ReportedClass> drained(XMLStreamReader reader, Path report) {
        var seen = new Seen();
        var more = success(true);

        while (more.fold(_ -> false, again -> again)) {
            more = step(reader, seen, report);
        }

        return more.flatMap(_ -> seen.reported(report));
    }

    private static Result<Boolean> step(XMLStreamReader reader, Seen seen, Path report) {
        return Result.lift(thrown -> ReportCounter.failed(report, thrown),
                           reader::hasNext)
                     .flatMap(has -> has
                                     ? Result.lift(thrown -> ReportCounter.failed(report, thrown),
                                                   reader::next)
                                             .map(kind -> seen.see(kind, reader))
                                     : success(false));
    }

    /// What the events of one report showed so far: the first testcase's classname, the testcase count, a DOCTYPE.
    final class Seen {
        private String classname = "";
        private int testcases;
        private boolean doctype;

        boolean see(int kind, XMLStreamReader reader) {
            doctype = doctype || kind == XMLStreamConstants.DTD;
            if (kind == XMLStreamConstants.START_ELEMENT && TESTCASE.equals(reader.getLocalName())) {
                classname = testcases == 0
                            ? option(reader.getAttributeValue(null, CLASSNAME)).or("")
                            : classname;
                testcases++;
            }

            return true;
        }

        Result<ReportedClass> reported(Path report) {
            return doctype
                   ? Malformed.malformed("report " + report, "a DOCTYPE is not allowed").result()
                   : success(ReportedClass.reportedClass(fileName(report), classname, testcases));
        }
    }

    private static String fileName(Path report) {
        return option(report.getFileName()).map(Path::toString)
                     .or("");
    }

    record unused() implements ReportedClasses {}
}

package org.pragmatica.temper.v2.agent.adapter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.manifest.ReportedClass;

import static org.pragmatica.lang.Option.option;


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
        return Result.lift(thrown -> ReportCounter.failed(report, thrown), () -> scanned(report));
    }

    private static ReportedClass scanned(Path report) throws IOException, XMLStreamException {
        try (var stream = Files.newInputStream(report)) {
            var reader = ReportCounter.factory().createXMLStreamReader(stream);
            var classname = "";
            var testcases = 0;

            while (reader.hasNext()) {
                var kind = reader.next();

                if (kind == XMLStreamConstants.DTD) {
                    throw new XMLStreamException("a DOCTYPE is not allowed");
                }

                if (kind == XMLStreamConstants.START_ELEMENT && TESTCASE.equals(reader.getLocalName())) {
                    classname = testcases == 0
                                ? option(reader.getAttributeValue(null, CLASSNAME)).or("")
                                : classname;
                    testcases++;
                }
            }

            return ReportedClass.reportedClass(fileName(report), classname, testcases);
        }
    }

    private static String fileName(Path report) {
        return option(report.getFileName()).map(Path::toString)
                     .or("");
    }

    record unused() implements ReportedClasses {}
}

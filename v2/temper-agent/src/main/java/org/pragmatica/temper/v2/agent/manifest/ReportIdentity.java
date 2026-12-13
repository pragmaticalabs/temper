package org.pragmatica.temper.v2.agent.manifest;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.utils.Causes;


/// The manifest's unit of identity (CTO ruling 2026-12-13): the class JUnit runs as a root, by its fully qualified name, on
/// both sides. A `@Nested` class never forms its own identity, and neither does a `@DisplayName`: the `classname` attribute of
/// a `<testcase>` is the binary name or the display text by plugin version and is read nowhere.
///
/// - Expected side, [#of(ClassInfo, ClassIndex)]: a `@Nested` class is its enclosing class's identity, up the chain; any
///   other runnable class (a top-level or a static member class, which surefire files under its own report) is its own
///   binary name. No name is ever split, so a `$` in a top-level class's own name is only a character.
/// - Reported side, [#of(String)]: the name in the report file `TEST-<name>.xml`, the identity surefire and failsafe
///   guarantee. A file not so named is refused, never skipped.
public sealed interface ReportIdentity {
    String PREFIX = "TEST-";
    String SUFFIX = ".xml";

    /// A report file that is not `TEST-<name>.xml`.
    record NotAReport(String file, String message) implements Cause.Terminal {
        static final Fn1<NotAReport, String> FACTORY = Causes.forOneValue("Report file %s is not named TEST-<class>.xml",
                                                                          NotAReport::new);
    }

    /// The identity of a class the plugin runs: itself, or for a `@Nested` class the identity of its enclosing class. An
    /// enclosing class the reactor did not compile (a jar's) is its own identity.
    static String of(ClassInfo type, ClassIndex index) {
        return type.outerName()
                   .filter(_ -> type.nested())
                   .map(outer -> index.find(outer)
                                      .map(host -> of(host, index))
                                      .or(outer))
                   .or(type.binaryName());
    }

    /// The identity a report file names.
    static Result<String> of(String reportFile) {
        return isReportName(reportFile)
               ? Result.success(reportFile.substring(PREFIX.length(),
                                                     reportFile.length() - SUFFIX.length()))
               : NotAReport.FACTORY.apply(reportFile).result();
    }

    /// The one decision of which files are reports: `TEST-*.xml`. Every reader of report files selects with it, so a
    /// malformed one (`TEST-.xml`) is selected and then refused by [#of(String)], never skipped.
    static boolean isReportFile(String file) {
        return file.startsWith(PREFIX) && file.endsWith(SUFFIX);
    }

    private static boolean isReportName(String file) {
        return isReportFile(file) && file.length() > PREFIX.length() + SUFFIX.length();
    }

    record unused() implements ReportIdentity {}
}

package org.pragmatica.temper.v2.agent.manifest;

import org.pragmatica.lang.Result;


/// One test report the run left behind: its [ReportIdentity], read from its file name (`TEST-pkg.Outer.xml`), and how many
/// `<testcase>` elements it holds. A report with none is still present (FI13 suspended, see [ReportedSet]). The `classname` of its cases is not kept: it is
/// the binary name or the display text by plugin version, never an identity. A file not named as a report is refused.
public record ReportedClass(String identity, int testcases) {
    public static Result<ReportedClass> reportedClass(String reportFile, int testcases) {
        return ReportIdentity.of(reportFile).map(identity -> new ReportedClass(identity, testcases));
    }
}

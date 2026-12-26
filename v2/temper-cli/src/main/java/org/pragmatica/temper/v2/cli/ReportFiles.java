package org.pragmatica.temper.v2.cli;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;


/// The files the report verbs write. The adapter writes to disk (`adapter.DiskReportFiles`); `NONE` refuses.
public interface ReportFiles {
    String PREFIX = "TEST-";
    String SUFFIX = ".xml";
    ReportFiles NONE = new Unwired();

    /// One report file: its path below the directory and its text.
    record Report(String path, String content) {
        public static Report report(String path, String content) {
            return new Report(path, content);
        }
    }

    /// The text to `file`, which must not exist.
    Result<Unit> writeNew(String file, String text);
    /// The absolute form of `dir`, refused when it already holds a report file (it need not exist).
    Result<String> emptyRoot(String dir);
    /// The reports below `root`. No path may leave it, which is checked before the first file is written.
    Result<Unit> store(String root, List<Report> reports);

    static boolean isReportName(String name) {
        return name.startsWith(PREFIX) && name.endsWith(SUFFIX);
    }

    record Unwired() implements ReportFiles {
        @Override
        public Result<Unit> writeNew(String file, String text) {
            return Refusal.usage("reports: nothing writes files here").result();
        }

        @Override
        public Result<String> emptyRoot(String dir) {
            return Refusal.usage("fetch: nothing writes files here").result();
        }

        @Override
        public Result<Unit> store(String root, List<Report> reports) {
            return Refusal.usage("fetch: nothing writes files here").result();
        }
    }
}

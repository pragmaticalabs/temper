package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.pragmatica.temper.v2.agent.report.LaunchMarker;

/// Report XML as surefire and failsafe write it, planted into a temp tree.
final class ReportFixture {
    /// A marker every fixture file is newer than: a tree whose reports no run is attributed to, counted whole.
    static final LaunchMarker EVERY = LaunchMarker.launchMarker(1).unwrap();

    private ReportFixture() {}

    static String ok(String classname, String name) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\" time=\"0.01\"/>";
    }

    static String skipped(String classname, String name) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"><skipped/></testcase>";
    }

    static String failure(String classname, String name, String text) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"><failure message=\"m\" type=\"t\">" + text
               + "</failure></testcase>";
    }

    static String error(String classname, String name, String text) {
        return "<testcase name=\"" + name + "\" classname=\"" + classname + "\"><error message=\"m\" type=\"t\">" + text
               + "</error></testcase>";
    }

    /// `<root>/<module>/target/<plugin>-reports/TEST-<file>.xml`; `declared` is the `tests=` attribute, whatever the elements say.
    static Path report(Path root, String module, String plugin, String file, int declared, String... cases) {
        return write(root.resolve(module).resolve("target").resolve(plugin + "-reports").resolve("TEST-" + file + ".xml"),
                     declared,
                     cases);
    }

    static Path write(Path target, int declared, String... cases) {
        var xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"s\" tests=\"" + declared + "\">\n"
                  + String.join("\n", cases) + "\n</testsuite>\n";

        return text(target, xml);
    }

    static Path text(Path target, String text) {
        try {
            Files.createDirectories(target.getParent());
            return Files.writeString(target, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

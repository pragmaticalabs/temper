package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Instrument check for the call gate's scope: the gate analyses the classes on this module's classpath, so every v2 module
/// with Java sources must be a dependency here. A module added to `v2/pom.xml` and not here would sit outside the gate.
class GateCoversEveryModuleTest {
    private static final Pattern MODULE = Pattern.compile("<module>([^<]+)</module>");

    @Test
    void everyV2ModuleWithJavaSources_isADependencyOfArchTests() throws IOException {
        var v2 = Path.of("").toAbsolutePath().getParent();
        var archPom = Files.readString(Path.of("pom.xml"));
        var missing = new ArrayList<String>();
        var modules = MODULE.matcher(Files.readString(v2.resolve("pom.xml"))).results().map(match -> match.group(1)).toList();

        for (var module : modules) {
            if (Files.isDirectory(v2.resolve(module).resolve("src/main/java")) && !archPom.contains("<artifactId>" + module + "</artifactId>")) {
                missing.add(module);
            }
        }

        assertThat(modules).contains("temper-protocol", "temper-terms-client");
        assertThat(missing).as("v2 modules with Java sources that arch-tests does not depend on").isEqualTo(List.<String>of());
    }
}

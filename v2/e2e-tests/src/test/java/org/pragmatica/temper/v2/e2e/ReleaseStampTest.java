package org.pragmatica.temper.v2.e2e;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarInputStream;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-RELEASE-R1 (b), #301 B3: the published Terra archive carries the TIP it was built for, inside: temperd's own jar in the archive's lib/ has
/// `Implementation-Version` = `-Dtemper.tip` ("dev" by default), which temper-release's smoke compares with the gated SHA. This module builds
/// after temperd (it depends on it), so temperd's `package` output is on disk here under any test selector.
class ReleaseStampTest {
    static final Path TEMPERD_TARGET = Path.of("..", "temperd", "target");
    static final String TEMPERD_JAR = "lib/org.pragmatica.temper.v2_temperd_jar_";

    private static Path archive() throws IOException {
        try (var files = Files.list(TEMPERD_TARGET)) {
            var found = files.filter(p -> p.getFileName().toString().endsWith("-terra.zip")).toList();

            assertThat(found).as("<<exactly one Terra archive in temperd/target>>").hasSize(1);
            return found.getFirst();
        }
    }

    @Test
    void theTerraArchivesTemperdJarIsStampedWithTheBuildTip() throws Exception {
        try (var zip = new ZipFile(archive().toFile())) {
            List<String> jars = zip.stream().map(e -> e.getName()).filter(n -> n.startsWith(TEMPERD_JAR) && n.endsWith(".jar")).toList();

            assertThat(jars).as("<<temperd's own jar in lib/, the name the release smoke looks for>>").hasSize(1);

            var bytes = zip.getInputStream(zip.getEntry(jars.getFirst())).readAllBytes();

            try (var jar = new JarInputStream(new ByteArrayInputStream(bytes))) {
                assertThat(jar.getManifest()).as("<<a manifest>>").isNotNull();
                assertThat(jar.getManifest().getMainAttributes().getValue("Implementation-Version")).isEqualTo(System.getProperty("temper.tip", "dev"));
            }
        }
    }
}

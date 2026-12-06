package org.pragmatica.temper.v2.agent.manifest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;

/// A workspace with compiled test classes and the files the unit's effective-POM step leaves: the effective POM at the `-Doutput=` path and the step's exit.
final class CollectorFixture {
    static final String OUTPUT = "-Doutput=${ws}/.home/.temper/effective-pom.xml";
    static final ManifestSpec SPEC = ManifestSpec.manifestSpec(List.of("mvn",
                                                                       "-B",
                                                                       ManifestSpec.EFFECTIVE_POM_GOAL,
                                                                       OUTPUT,
                                                                       "-Dmaven.repo.local=${ws}/.m2-local"),
                                                               Reach.INTEGRATION_TEST,
                                                               Map.of(),
                                                               Option.none(),
                                                               Option.none());

    private CollectorFixture() {}

    static String pom(Path workspace) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<project xmlns=\"http://maven.apache.org/POM/4.0.0\">\n"
               + "<groupId>org.acme</groupId><artifactId>solo</artifactId>\n<build>\n"
               + "<testSourceDirectory>" + workspace + "/src/test/java</testSourceDirectory>\n"
               + "<outputDirectory>" + workspace + "/target/classes</outputDirectory>\n"
               + "<testOutputDirectory>" + workspace + "/target/test-classes</testOutputDirectory>\n"
               + "<directory>" + workspace + "/target</directory>\n<plugins><plugin>\n"
               + "<artifactId>maven-surefire-plugin</artifactId><version>3.5.4</version>\n"
               + "<executions><execution><id>default-test</id><phase>test</phase><goals><goal>test</goal></goals></execution></executions>\n"
               + "</plugin></plugins>\n</build>\n</project>\n";
    }

    /// What the unit's effective-POM step leaves for the agent (`job.sh`, C-S4H-GC-POM item 2): its exit in `<out>/pom-exit` and, when it wrote one, the effective POM at the `-Doutput=` path.
    static void pomStep(Path workspace, Path out, int exit, Option<String> xml) {
        xml.onPresent(text -> write(outputOf(workspace), text));
        write(out.resolve("pom-exit"), exit + "\n");
    }

    static Path outputOf(Path workspace) {
        return workspace.resolve(".home/.temper/effective-pom.xml");
    }

    static void testClass(Path classes, SyntheticClass type) {
        write(classes.resolve(type.info().binaryName().replace('.', '/') + ".class"), type.bytes());
    }

    static void write(Path file, String text) {
        write(file, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static void write(Path file, byte[] bytes) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

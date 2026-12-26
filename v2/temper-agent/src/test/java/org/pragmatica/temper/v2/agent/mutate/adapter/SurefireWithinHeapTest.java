package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// #622: the mutate program (`-Xmx256m`) reads a report in memory that does not depend on its size: a 200 MiB CDATA section, plain
/// character data and attribute of a `<failure>` under a 128 MiB heap, each in a JVM of its own. The failing test is still found.
class SurefireWithinHeapTest {
    private static final long BIG = 200L << 20;

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void filled(OutputStream out, String unit) throws IOException {
        var chunk = unit.repeat((1 << 20) / unit.getBytes(StandardCharsets.UTF_8).length).getBytes(StandardCharsets.UTF_8);

        for (long done = 0; done < BIG; done += chunk.length) {
            out.write(chunk);
        }
    }

    private static void check(Path workspace, String before, String unit, String after) throws Exception {
        var file = Files.createDirectories(workspace.resolve("target/surefire-reports")).resolve("TEST-p.LoudTest.xml");

        try (OutputStream out = Files.newOutputStream(file)) {
            write(out, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite><testcase classname=\"p.LoudTest\" name=\"ok\"/>" + before);
            filled(out, unit);
            write(out, after + "</testsuite>\n");
        }

        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var process = new ProcessBuilder(java, "-Xmx128m", "-cp", System.getProperty("java.class.path"), SurefireChild.class.getName(), workspace.toString())
                .redirectErrorStream(true)
                .start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor(10, TimeUnit.MINUTES)).isTrue();
        assertThat(process.exitValue()).as(output).isZero();
        assertThat(output).contains("{p.LoudTest=2}").contains("[p.LoudTest#bad]");
    }

    private static final String FAILING = "<testcase classname=\"p.LoudTest\" name=\"bad\">";

    @Test
    void aHugeCdataSection(@TempDir Path workspace) throws Exception {
        check(workspace, FAILING + "<failure><![CDATA[", "boom\n", "]]></failure></testcase>");
    }

    @Test
    void aHugePlainText(@TempDir Path workspace) throws Exception {
        check(workspace, FAILING + "<failure/></testcase><system-err>", "boom\n", "</system-err>");
    }

    @Test
    void aHugeAttributeOfAFailure(@TempDir Path workspace) throws Exception {
        check(workspace, FAILING + "<failure message=\"", "at p.Loud.run(Loud.java:1)&#10;&lt;init&gt; é€ &quot;x&quot;\t", "\"/></testcase>");
    }
}

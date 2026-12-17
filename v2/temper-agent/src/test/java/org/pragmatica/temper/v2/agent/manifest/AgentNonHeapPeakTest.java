package org.pragmatica.temper.v2.agent.manifest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;

/// #439 measurement: the agent's manifest read, flat out, in a JVM under the unit's real flags and `-XX:NativeMemoryTracking=summary`. The parent samples `jcmd VM.native_memory`
/// and the process's peak resident set and reports, per category, the largest committed figure it saw.
class AgentNonHeapPeakTest {
    private static final long MIB = 1L << 20;
    private static final Pattern CATEGORY = Pattern.compile("^-\\s+(.+?) \\(reserved=(\\d+)KB, committed=(\\d+)KB\\)");
    private static final Pattern TOTAL = Pattern.compile("^Total: reserved=(\\d+)KB, committed=(\\d+)KB");

    private static void workspace(Path workspace, Path out) {
        for (var c = 0; c < 1500; c++) {
            var type = SyntheticClass.type("p.Big" + c + "Test");

            for (var m = 0; m < 200; m++) {
                type.method("test" + m, SyntheticClass.TEST);
            }
            CollectorFixture.testClass(workspace.resolve("target/test-classes"), type);
        }
        var dependencies = new StringBuilder("<dependencies>");

        for (var d = 0; d < 60_000; d++) {
            dependencies.append("<dependency><groupId>g").append(d).append("</groupId><artifactId>a").append(d).append("</artifactId><version>1</version></dependency>");
        }
        dependencies.append("</dependencies></project>");
        CollectorFixture.pomStep(workspace, out, 0, Option.some(CollectorFixture.pom(workspace).replace("</project>", dependencies.toString())));
    }

    private static String run(Path dir, String... args) throws IOException, InterruptedException {
        var process = new ProcessBuilder(args).redirectErrorStream(true).directory(dir.toFile()).start();
        var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        process.waitFor(2, TimeUnit.MINUTES);
        return text;
    }

    private static String peakRss(long pid) throws IOException {
        var status = Path.of("/proc/" + pid + "/status");

        return Files.exists(status) ? Files.readAllLines(status).stream().filter(l -> l.startsWith("VmHWM") || l.startsWith("VmRSS")).reduce("", (a, b) -> a + " " + b) : "n/a";
    }

    @Test
    void measure(@TempDir Path root) throws Exception {
        var seconds = Integer.getInteger("temper.measure.seconds", 120);
        var workspace = root.resolve("ws");
        var out = root.resolve("out");

        workspace(workspace, out);
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var flags = new ArrayList<String>(List.of(java, "-XX:+UseCompactObjectHeaders", "-XX:+UseSerialGC", "-Xmx1207959552", "-XX:NativeMemoryTracking=summary", "-cp",
                                                            System.getProperty("java.class.path"), ManifestLoadChild.class.getName(), workspace.toString(), out.toString(), "" + seconds));
        var child = new ProcessBuilder(flags).redirectErrorStream(true).start();
        var peaks = new LinkedHashMap<String, Long>();
        var peakTotal = 0L;
        var peakNonHeap = 0L;
        var rss = "n/a";

        while (child.isAlive()) {
            Thread.sleep(1000);
            var summary = run(root, Path.of(System.getProperty("java.home"), "bin", "jcmd").toString(), "" + child.pid(), "VM.native_memory", "summary");
            long heap = 0;

            for (var line : summary.split("\n")) {
                var category = CATEGORY.matcher(line);
                var total = TOTAL.matcher(line);

                if (category.find()) {
                    var committed = Long.parseLong(category.group(3)) * 1024;

                    peaks.merge(category.group(1), committed, Math::max);
                    if (category.group(1).startsWith("Java Heap")) {
                        heap = committed;
                    }
                } else if (total.find()) {
                    var committed = Long.parseLong(total.group(2)) * 1024;

                    peakTotal = Math.max(peakTotal, committed);
                    peakNonHeap = Math.max(peakNonHeap, committed - heap);
                }
            }
            var now = peakRss(child.pid());

            rss = now.equals("n/a") ? rss : now;
        }
        var output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        System.out.println("NMT-MEASURE child output: " + output.trim());
        peaks.forEach((name, bytes) -> System.out.println("NMT-MEASURE category " + name + " peak-committed-MiB=" + bytes / MIB));
        System.out.println("NMT-MEASURE peak-total-committed-MiB=" + peakTotal / MIB + " peak-nonheap-committed-MiB=" + peakNonHeap / MIB + " rss=" + rss);
        assertThat(child.exitValue()).as(output).isZero();
    }
}

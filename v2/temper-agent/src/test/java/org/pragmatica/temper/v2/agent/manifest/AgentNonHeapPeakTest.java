package org.pragmatica.temper.v2.agent.manifest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.seam.HostPath;

import static org.assertj.core.api.Assertions.assertThat;

/// C-439 (#439), the enforcer: the agent's manifest read, flat out, in a JVM that runs under the JVM flags of `ops/v2/agent/temper-agent.service` (its caps, Serial GC) and the `-Xmx` temper-terms
/// derives for the shipped terms, with `-XX:NativeMemoryTracking=summary`. The parent samples `jcmd VM.native_memory` once a second. Per sample the non-heap figure is the total committed minus the Java
/// heap committed (the per-category peaks happen at different times, so their sum is only an upper bound; it is printed, not asserted). The largest non-heap figure seen, and heap + non-heap, must stay
/// inside what `derive agent non_heap` and `derive agent memory_max` allow, and the child must end 0 (no `OutOfMemoryError`, no failed read). A build host runs it without root.
/// The measurement is of the read alone; the production agent also polls, uploads and seals (its kernel record on c15 shows at least 267 MiB outside the heap), which is why the bound pinned in temper-terms
/// is not this figure: it is the enforced caps plus budgets, and the production figure is the evidence the budgets suffice.
class AgentNonHeapPeakTest {
    private static final long MIB = 1L << 20;
    private static final Pattern CATEGORY = Pattern.compile("^-\\s+(.+?) \\(reserved=(\\d+)KB, committed=(\\d+)KB\\)");
    private static final Pattern TOTAL = Pattern.compile("^Total: reserved=(\\d+)KB, committed=(\\d+)KB");
    private static final Path UNIT = Path.of("..", "..", "ops", "v2", "agent", "temper-agent.service");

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

    private static String run(String... args) throws IOException, InterruptedException {
        var process = new ProcessBuilder(args).redirectErrorStream(true).start();
        var text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        process.waitFor(2, TimeUnit.MINUTES);
        return text;
    }

    /// `derive agent <field>` of the real temper-terms program over the shipped terms fixture (A = 1610625081, the figure on the cloud hosts), on a meminfo big enough for any host.
    private static long derived(Path root, String field) throws Exception {
        var terms = root.resolve("terms");
        var meminfo = root.resolve("meminfo");

        if (!Files.exists(terms)) {
            Files.copy(Path.of(AgentNonHeapPeakTest.class.getResource("/terms-fixture.toml").toURI()), terms);
            Files.writeString(meminfo, "MemTotal:       999999999999 kB\nMemFree:        999999999999 kB\nKReclaimable:   1000 kB\n");
        }
        var answer = run("python3", "-I", System.getProperty("temper.terms.script"), "derive", "agent", field, "--terms-file", terms.toString(), "--meminfo-file", meminfo.toString());

        return Long.parseLong(answer.trim());
    }

    /// The JVM flags of the unit's ExecStart that are not the heap or the jar: what the agent runs under in production.
    private static List<String> unitFlags() throws IOException {
        var exec = Files.readAllLines(UNIT).stream().filter(line -> line.startsWith("ExecStart=")).findFirst().orElseThrow();

        return Arrays.stream(exec.split(" ")).filter(word -> word.startsWith("-XX:") || word.startsWith("-Xss")).toList();
    }

    private static String peakRss(long pid) throws IOException {
        var status = Path.of(HostPath.PROC_STATUS.of(pid));

        try {
            return Files.readAllLines(status).stream().filter(l -> l.startsWith("VmHWM")).findFirst().orElse("n/a");
        } catch (IOException e) {
            return "n/a";
        }
    }

    @Test
    void theManifestReadUnderTheUnitsFlags_staysInsideTheNonHeapBoundAndMemoryMax(@TempDir Path root) throws Exception {
        var seconds = Integer.getInteger("temper.measure.seconds", 90);
        var xmx = derived(root, "xmx");
        var nonHeapBound = derived(root, "non_heap");
        var memoryMax = derived(root, "memory_max");
        var workspace = root.resolve("ws");
        var out = root.resolve("out");

        workspace(workspace, out);
        var flags = new ArrayList<String>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-XX:NativeMemoryTracking=summary"));

        flags.addAll(unitFlags());
        flags.addAll(List.of("-Xmx" + xmx, "-cp", System.getProperty("java.class.path"), ManifestLoadChild.class.getName(), workspace.toString(), out.toString(), "" + seconds));
        var child = new ProcessBuilder(flags).redirectErrorStream(true).start();
        var categoryPeaks = new LinkedHashMap<String, Long>();
        var peakNonHeap = 0L;
        var peakTotal = 0L;
        var rss = "n/a";
        var samples = 0;

        while (child.isAlive()) {
            Thread.sleep(1000);
            long heap = 0;
            long total = 0;

            for (var line : run(Path.of(System.getProperty("java.home"), "bin", "jcmd").toString(), "" + child.pid(), "VM.native_memory", "summary").split("\n")) {
                var category = CATEGORY.matcher(line);
                var sum = TOTAL.matcher(line);

                if (category.find()) {
                    var committed = Long.parseLong(category.group(3)) * 1024;

                    categoryPeaks.merge(category.group(1), committed, Math::max);
                    heap = category.group(1).startsWith("Java Heap") ? committed : heap;
                } else if (sum.find()) {
                    total = Long.parseLong(sum.group(2)) * 1024;
                }
            }
            samples += heap > 0 && total > heap ? 1 : 0;
            peakNonHeap = Math.max(peakNonHeap, total - heap);
            peakTotal = Math.max(peakTotal, total);
            var current = peakRss(child.pid());

            rss = current.equals("n/a") ? rss : current;
        }
        var output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        System.out.println("NMT-MEASURE flags=" + flags.subList(0, flags.size() - 6) + " child=" + output.trim());
        categoryPeaks.forEach((name, bytes) -> System.out.println("NMT-MEASURE category " + name + " peak-committed-MiB=" + bytes / MIB));
        System.out.println("NMT-MEASURE sum-of-category-peaks-MiB=" + categoryPeaks.entrySet().stream().filter(e -> !e.getKey().startsWith("Java Heap")).mapToLong(e -> e.getValue() / MIB).sum()
                           + " peak-nonheap-same-sample-MiB=" + peakNonHeap / MIB + " peak-total-MiB=" + peakTotal / MIB + " bound-MiB=" + nonHeapBound / MIB + " memory-max-MiB=" + memoryMax / MIB + " " + rss);
        System.out.println("NMT-MEASURE valid-samples=" + samples);
        assertThat(samples).as("at least one sample parsed with heap > 0 and total > heap (positive control): %s", output).isGreaterThanOrEqualTo(1);
        assertThat(child.exitValue()).as("the child ends 0: %s", output).isZero();
        assertThat(peakNonHeap).as("largest non-heap committed in one sample, against the pinned bound").isLessThanOrEqualTo(nonHeapBound);
        assertThat(peakTotal).as("heap + non-heap committed against MemoryMax").isLessThanOrEqualTo(memoryMax);
    }
}
